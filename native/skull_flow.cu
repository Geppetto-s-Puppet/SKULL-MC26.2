// SKULL -- GPU swarm pathfinding.
//
// What runs here is not "A* on the GPU". Per-agent A* is the wrong shape for a GPU: every
// agent walks its own frontier, in its own order, touching its own scattered nodes, and a
// warp of thirty-two zombies spends its life waiting for whichever of the thirty-two has
// the worst branch. Moving it here would buy nothing and cost a bus round trip per mob.
//
// What is the right shape is the field. One multi-source Dijkstra over the voxels around
// the quarry gives, for every cell at once, the cost of reaching the nearest seed and the
// cell to step to next. A thousand zombies then read one cell each, so the cost of the
// search stops depending on how many of them there are. That is the property worth having,
// and it is the one the CPU cannot buy at any price.
//
// The solve is chaotic relaxation: every cell repeatedly takes the best offer from its
// successors, in place, with no ordering and no locks. Racing is safe because costs only
// ever fall and each cell is written by exactly one thread, so `next` always points at a
// strictly cheaper cell and the chain can never close into a loop.
//
// Two things keep a pass cheap, and both are about not doing work twice:
//
//   - Only cells the creature could be in are visited. Those are a few in a hundred, so they
//     are packed into a list first and everything after that is indexed by position in the list.
//   - Where a mob can go from a cell depends on the terrain and not on the costs, so it is
//     worked out once, before the first pass, and written down. Tracing every jump arc again
//     on every pass was nearly all of what a solve used to cost.
//
// The creatures do not all move the same way, so there is one graph per way of moving and a
// solve is told which. Everything that tells them apart is in k_mask and k_edges -- which
// cells exist, and which moves leave them. Once that is written down a wall, a lake and a
// meadow are the same list of numbers, and the relaxation cannot tell which it was handed.
//
// Cell layout is (y * sz + z) * sx + x, so x is contiguous and a warp reads one cache line.

#include <cuda_runtime.h>
#include <math.h>
#include <string.h>

#define SK_SOLID   1u   /* blocksMotion: the body cannot be here */
#define SK_DANGER  2u   /* lava, fire, magma, cactus: treated as wall */
#define SK_FLUID   4u   /* water: passable, but charged for */

#define M_OPEN 1u       /* derived: a body cell */
#define M_WALK 2u       /* derived: somewhere the mob can stand */
#define M_HOLD 4u       /* derived: somewhere a Climber can hang on, floor or no floor */
#define M_SWIM 8u       /* derived: water with room in it */

/* Ways of moving, in the order of FlowField.Gait. */
#define GAIT_WALK    0
#define GAIT_LEAP    1
#define GAIT_CLIMB   2
#define GAIT_STEALTH 3
#define GAIT_SWIM    4
#define GAIT_COUNT   5

/* What the caller sends as `rules`, in the order of FlowSolver.rules. */
#define RULE_MAX_DROP    0
#define RULE_MAX_PASSES  1
#define RULE_FALL_COST   2
#define RULE_JUMP_COST   3
#define RULE_FLUID_COST  4
#define RULE_JUMP_SPAN   5
#define RULE_CLIMB_COST  6
#define RULE_ALONG_COST  7
#define RULE_LETGO_COST  8
#define RULE_LETGO_DROP  9
#define RULE_CEILINGS   10
#define RULE_VIEW_COST  11
#define RULE_VIEW_COS   12
#define RULE_VIEW_RANGE 13
#define RULE_COUNT      14

/* More pairs of eyes than this in one box and the rest go unhidden from. */
#define MAX_WATCHERS 16

#define SK_INF 1.0e30f

#define SK_OK              0
#define SK_ERR_NO_DEVICE  -1
#define SK_ERR_ALLOC      -2
#define SK_ERR_LAUNCH     -3
#define SK_ERR_ARGS       -4
#define SK_ERR_NOT_READY  -5

#define JUMP_COUNT 80

/* The jump offsets, and they are the same set SkullNodeEvaluator builds on the CPU: every
   (dx,dz) whose length is between the shortest hop worth an edge and the longest a sprinting
   mob can clear. Sorted by span, nearest first, which is only cosmetic here -- the device
   tries all of them -- but keeps the two implementations readable side by side.

   Getting this table wrong is quiet and specific: an offset that is missing is a gap that
   cannot be crossed, and the field simply reports the far side as unreachable. It was short
   by exactly the four-block hops once, and a three-wide trench was a wall. */
__device__ __constant__ int c_jump[JUMP_COUNT][2];

static const int H_JUMP[JUMP_COUNT][2] = {
    {-2,  0}, { 0, -2}, { 0,  2}, { 2,  0},
    {-2, -1}, {-2,  1}, {-1, -2}, {-1,  2},
    { 1, -2}, { 1,  2}, { 2, -1}, { 2,  1},
    {-2, -2}, {-2,  2}, { 2, -2}, { 2,  2},
    {-3,  0}, { 0, -3}, { 0,  3}, { 3,  0},
    {-3, -1}, {-3,  1}, {-1, -3}, {-1,  3},
    { 1, -3}, { 1,  3}, { 3, -1}, { 3,  1},
    {-3, -2}, {-3,  2}, {-2, -3}, {-2,  3},
    { 2, -3}, { 2,  3}, { 3, -2}, { 3,  2},
    {-4,  0}, { 0, -4}, { 0,  4}, { 4,  0},
    {-4, -1}, {-4,  1}, {-1, -4}, {-1,  4},
    { 1, -4}, { 1,  4}, { 4, -1}, { 4,  1},
    {-3, -3}, {-3,  3}, { 3, -3}, { 3,  3},
    {-4, -2}, {-4,  2}, {-2, -4}, {-2,  4},
    { 2, -4}, { 2,  4}, { 4, -2}, { 4,  2},
    {-5,  0}, {-4, -3}, {-4,  3}, {-3, -4},
    {-3,  4}, { 0, -5}, { 0,  5}, { 3, -4},
    { 3,  4}, { 4, -3}, { 4,  3}, { 5,  0},
    {-5, -1}, {-5,  1}, {-1, -5}, {-1,  5},
    { 1, -5}, { 1,  5}, { 5, -1}, { 5,  1},
};

__device__ __forceinline__ int sk_idx(int x, int y, int z, int sx, int sz) {
    return (y * sz + z) * sx + x;
}

/* Derives, per cell, whether a body fits and whether a mob can stand there. Doing this on
   the GPU is why the host ships only one byte of raw block data per cell: the headroom and
   floor questions, three more reads each, never cross the bus. */
__global__ void k_mask(const unsigned char* flags, unsigned char* mask,
                       int sx, int sy, int sz, int ceilings) {
    int i = blockIdx.x * blockDim.x + threadIdx.x;
    int n = sx * sy * sz;
    if (i >= n) {
        return;
    }
    int y = i / (sx * sz);
    unsigned char f = flags[i];
    unsigned char m = 0;
    if (!(f & SK_SOLID) && !(f & SK_DANGER)) {
        m |= M_OPEN;
    }
    if ((m & M_OPEN) && y > 0 && y + 1 < sy) {
        int layer = sx * sz;
        unsigned char up = flags[i + layer];
        unsigned char down = flags[i - layer];
        bool headroom = !(up & SK_SOLID) && !(up & SK_DANGER);
        if (headroom && (down & SK_SOLID)) {
            m |= M_WALK;
        }
        /* Square contact only: the floor, a roof directly overhead, or a face against one of
           the two cells the body fills. Never in water, where a Climber swims instead. */
        if (headroom && !(f & SK_FLUID)) {
            int x = i % sx;
            int z = (i / sx) % sz;
            bool held = (down & SK_SOLID)
                    || (ceilings && y + 2 < sy && (flags[i + 2 * layer] & SK_SOLID));
            for (int body = 0; body < 2 && !held; body++) {
                int at = i + body * layer;
                held = (x > 0 && (flags[at - 1] & SK_SOLID))
                        || (x + 1 < sx && (flags[at + 1] & SK_SOLID))
                        || (z > 0 && (flags[at - sx] & SK_SOLID))
                        || (z + 1 < sz && (flags[at + sx] & SK_SOLID));
            }
            if (held) {
                m |= M_HOLD;
            }
        }
    }
    /* A Leech is under a block tall, so one cell of water is all the room it needs. */
    if ((m & M_OPEN) && (f & SK_FLUID)) {
        m |= M_SWIM;
    }
    mask[i] = m;
}

/* Blanks a cost and a next array, whichever pair it is handed: the list's or the box's. */
__global__ void k_seed(float* cost, int* next, int n) {
    int i = blockIdx.x * blockDim.x + threadIdx.x;
    if (i < n) {
        cost[i] = SK_INF;
        next[i] = -1;
    }
}

/* Packs the cells this gait can be in into a list. `slot` is the way back, from cell to
   position, and is only ever filled in -- or read -- for a cell that is on the list. */
__global__ void k_collect(const unsigned char* mask, unsigned int kind,
                          int* list, int* slot, int* count, int n) {
    int i = blockIdx.x * blockDim.x + threadIdx.x;
    if (i < n && (mask[i] & kind)) {
        int k = atomicAdd(count, 1);
        list[k] = i;
        slot[i] = k;
    }
}

__global__ void k_pin(float* cost, int n, const int* seeds, int seedCount) {
    int i = blockIdx.x * blockDim.x + threadIdx.x;
    if (i < seedCount) {
        int s = seeds[i];
        if (s >= 0 && s < n) {
            cost[s] = 0.0f;
        }
    }
}

/* The same seeds, pinned in the list. One that is somewhere this gait cannot be has no place
   in it, and nothing could ever have stepped onto it anyway. */
__global__ void k_pinSlot(const unsigned char* mask, unsigned int kind, const int* slot,
                          float* cost, int n, const int* seeds, int seedCount) {
    int i = blockIdx.x * blockDim.x + threadIdx.x;
    if (i < seedCount) {
        int s = seeds[i];
        if (s >= 0 && s < n && (mask[s] & kind)) {
            cost[slot[s]] = 0.0f;
        }
    }
}

struct Params {
    int sx, sy, sz;
    int gait;
    int maxDrop;
    float fallCost;
    float jumpCost;
    float fluidCost;
    float maxJumpSpan;
    float climbCost;
    float alongCost;
    float letGoCost;
    int letGoDrop;
    float viewCost;
    float viewCos;
    float viewRange;
    int watchers;
    float watcher[MAX_WATCHERS][6];   /* eye and gaze, in box coordinates */
};

/* Where a step in direction (dx,dz) actually lands: level, one up, or the first floor
   within the drop the mob will accept. Returns -1 if there is nowhere to put a foot. */
__device__ __forceinline__ int sk_landing(const unsigned char* mask, const Params& p,
                                          int x, int y, int z, int nx, int nz,
                                          float* extra) {
    int sx = p.sx, sy = p.sy, sz = p.sz;
    if (mask[sk_idx(nx, y, nz, sx, sz)] & M_WALK) {
        *extra = 0.0f;
        return y;
    }
    if (y + 2 < sy
            && (mask[sk_idx(nx, y + 1, nz, sx, sz)] & M_WALK)
            && (mask[sk_idx(x, y + 1, z, sx, sz)] & M_OPEN)) {
        *extra = p.jumpCost;
        return y + 1;
    }
    for (int d = 1; d <= p.maxDrop; d++) {
        int yy = y - d;
        if (yy < 1) {
            break;
        }
        unsigned char m = mask[sk_idx(nx, yy, nz, sx, sz)];
        if (m & M_WALK) {
            *extra = p.fallCost * (float) d;
            return yy;
        }
        /* A solid block on the way down is a ledge, not a route. */
        if (!(m & M_OPEN)) {
            break;
        }
    }
    return -1;
}

/* The gap itself. Body and head room the whole way across, and at least one column with no
   floor -- without that last test every jump edge would sit alongside ground the mob could
   simply walk, and the field would fill up with hops for no reason. */
__device__ __forceinline__ bool sk_arcClear(const unsigned char* mask, const Params& p,
                                            int x, int y, int z, int dx, int dz,
                                            int nx, int nz, float span) {
    int sx = p.sx, sz = p.sz;
    int samples = (int) ceilf(span * 2.0f);
    bool sawGap = false;
    for (int s = 1; s < samples; s++) {
        float t = (float) s / (float) samples;
        int ax = (int) floorf((float) x + 0.5f + (float) dx * t);
        int az = (int) floorf((float) z + 0.5f + (float) dz * t);
        if ((ax == x && az == z) || (ax == nx && az == nz)) {
            continue;
        }
        unsigned char feet = mask[sk_idx(ax, y, az, sx, sz)];
        if (!(feet & M_OPEN)) {
            return false;
        }
        if (!(mask[sk_idx(ax, y + 1, az, sx, sz)] & M_OPEN)) {
            return false;
        }
        if (!(feet & M_WALK)) {
            sawGap = true;
        }
    }
    return sawGap;
}

/* One cell's moves as they are found, written down by column -- all the first moves, then all
   the second ones -- so that a warp reads neighbouring memory. */
struct Moves {
    const int* slot;
    int* to;
    float* weight;
    int count;
    int k;
    int found;

    __device__ __forceinline__ void add(int cell, float cost) {
        to[found * count + k] = slot[cell];
        weight[found * count + k] = cost;
        found++;
    }
};

/* Whether anybody being hunted is looking this way. A cone, not a line of sight: the cone
   alone already pushes a route round the back of things. */
__device__ __forceinline__ bool sk_watched(const Params& p, int x, int y, int z) {
    for (int w = 0; w < p.watchers; w++) {
        float dx = (float) x + 0.5f - p.watcher[w][0];
        float dy = (float) y + 0.5f - p.watcher[w][1];
        float dz = (float) z + 0.5f - p.watcher[w][2];
        float far = sqrtf(dx * dx + dy * dy + dz * dz);
        if (far < 1.0e-3f || far > p.viewRange) {
            continue;
        }
        float facing = dx * p.watcher[w][3] + dy * p.watcher[w][4] + dz * p.watcher[w][5];
        if (facing >= p.viewCos * far) {
            return true;
        }
    }
    return false;
}

/* Steps, hops and drops: what anything on foot can do. */
__device__ __forceinline__ void sk_walkMoves(const unsigned char* mask, const Params& p,
                                             int x, int y, int z, float wade, Moves& moves) {
    int sx = p.sx, sz = p.sz;
    for (int d = 0; d < 8; d++) {
        int dx = (d < 4) ? ((d == 0) - (d == 1)) : ((d == 4 || d == 5) ? 1 : -1);
        int dz = (d < 4) ? ((d == 2) - (d == 3)) : ((d == 4 || d == 6) ? 1 : -1);
        int nx = x + dx;
        int nz = z + dz;
        if (nx < 1 || nz < 1 || nx >= sx - 1 || nz >= sz - 1) {
            continue;
        }
        /* A diagonal that clips two corners is a diagonal the body does not fit through. */
        if (dx && dz) {
            if (!(mask[sk_idx(nx, y, z, sx, sz)] & M_OPEN)
                    || !(mask[sk_idx(x, y, nz, sx, sz)] & M_OPEN)) {
                continue;
            }
        }
        float extra = 0.0f;
        int ny = sk_landing(mask, p, x, y, z, nx, nz, &extra);
        if (ny < 0) {
            continue;
        }
        if (p.gait == GAIT_STEALTH && sk_watched(p, nx, ny, nz)) {
            extra += p.viewCost;
        }
        float span = (dx && dz) ? 1.41421356f : 1.0f;
        moves.add(sk_idx(nx, ny, nz, sx, sz), span + extra + wade);
    }
}

__device__ __forceinline__ void sk_leapMoves(const unsigned char* mask, const Params& p,
                                             int x, int y, int z, float wade, Moves& moves) {
    int sx = p.sx, sz = p.sz;
    /* Jumping needs room to leave the ground at all. */
    if (!(mask[sk_idx(x, y + 1, z, sx, sz)] & M_OPEN)) {
        return;
    }
    for (int j = 0; j < JUMP_COUNT; j++) {
        int dx = c_jump[j][0];
        int dz = c_jump[j][1];
        float span = sqrtf((float) (dx * dx + dz * dz));
        if (span > p.maxJumpSpan) {
            continue;
        }
        int nx = x + dx;
        int nz = z + dz;
        if (nx < 1 || nz < 1 || nx >= sx - 1 || nz >= sz - 1) {
            continue;
        }
        if (!sk_arcClear(mask, p, x, y, z, dx, dz, nx, nz, span)) {
            continue;
        }
        float extra = 0.0f;
        int ny = sk_landing(mask, p, x, y, z, nx, nz, &extra);
        if (ny < 0) {
            continue;
        }
        /* Only the short hops reach the top of the arc; the long ones cannot climb. */
        if (ny > y && span > 3.2f) {
            continue;
        }
        moves.add(sk_idx(nx, ny, nz, sx, sz), p.jumpCost * span + extra + wade);
    }
}

/* Room for a whole body: the feet and the head. */
__device__ __forceinline__ bool sk_fits(const unsigned char* mask, const Params& p,
                                        int x, int y, int z) {
    return (mask[sk_idx(x, y, z, p.sx, p.sz)] & M_OPEN)
            && (mask[sk_idx(x, y + 1, z, p.sx, p.sz)] & M_OPEN);
}

/* The climbing moves, and they are SkullClimbNodeEvaluator's, one for one: up, along, round a
   corner, out and down from under a shelf, and letting go. A cell with a floor only gets the
   ones that leave the floor, since walking has already supplied the rest. */
__device__ __forceinline__ void sk_climbMoves(const unsigned char* mask, const Params& p,
                                              int x, int y, int z, float wade, Moves& moves) {
    int sx = p.sx, sy = p.sy, sz = p.sz;
    bool grounded = (mask[sk_idx(x, y, z, sx, sz)] & M_WALK) != 0;
    for (int dy = -1; dy <= 1; dy++) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int across = (dx != 0) + (dz != 0);
                /* Nothing goes round a corner and changes height in the one move, and going
                   straight down is a hanging move only. */
                if ((across == 0 && dy == 0) || (across == 2 && dy != 0)
                        || (across == 0 && dy < 0 && grounded)) {
                    continue;
                }
                int nx = x + dx, ny = y + dy, nz = z + dz;
                if (nx < 1 || nz < 1 || nx >= sx - 1 || nz >= sz - 1
                        || ny < 1 || ny >= sy - 2) {
                    continue;
                }
                unsigned char there = mask[sk_idx(nx, ny, nz, sx, sz)];
                if (!(there & M_HOLD) || (grounded && (there & M_WALK))) {
                    continue;
                }
                /* Made in two legs, one axis at a time, so one of the corners between here
                   and there has to have room for the body. Either will do. */
                if (across == 2) {
                    if (!sk_fits(mask, p, nx, y, z) && !sk_fits(mask, p, x, y, nz)) {
                        continue;
                    }
                } else if (across == 1 && dy != 0) {
                    if (!sk_fits(mask, p, x, ny, z) && !sk_fits(mask, p, nx, y, nz)) {
                        continue;
                    }
                }
                float span = sqrtf((float) (dx * dx + dy * dy + dz * dz));
                moves.add(sk_idx(nx, ny, nz, sx, sz),
                          span + (dy > 0 ? p.climbCost : p.alongCost) + wade);
            }
        }
    }
    if (grounded) {
        return;
    }
    for (int drop = 1; drop <= p.letGoDrop && y - drop >= 1; drop++) {
        unsigned char below = mask[sk_idx(x, y - drop, z, sx, sz)];
        if (!(below & M_OPEN) || (below & M_SWIM)) {
            return;
        }
        if (below & M_WALK) {
            moves.add(sk_idx(x, y - drop, z, sx, sz), (float) drop + p.letGoCost);
            return;
        }
    }
}

__device__ __forceinline__ void sk_swimMoves(const unsigned char* mask, const Params& p,
                                             int x, int y, int z, Moves& moves) {
    int sx = p.sx, sy = p.sy, sz = p.sz;
    for (int d = 0; d < 10; d++) {
        int dx = 0, dy = 0, dz = 0;
        if (d < 4) {
            dx = (d == 0) - (d == 1);
            dz = (d == 2) - (d == 3);
        } else if (d < 8) {
            dx = (d < 6) ? 1 : -1;
            dz = (d & 1) ? 1 : -1;
        } else {
            dy = (d == 8) ? 1 : -1;
        }
        int nx = x + dx, ny = y + dy, nz = z + dz;
        if (nx < 1 || nz < 1 || nx >= sx - 1 || nz >= sz - 1 || ny < 1 || ny >= sy - 2
                || !(mask[sk_idx(nx, ny, nz, sx, sz)] & M_SWIM)) {
            continue;
        }
        if (dx && dz && (!(mask[sk_idx(nx, y, z, sx, sz)] & M_SWIM)
                || !(mask[sk_idx(x, y, nz, sx, sz)] & M_SWIM))) {
            continue;
        }
        moves.add(sk_idx(nx, ny, nz, sx, sz), (dx && dz) ? 1.41421356f : 1.0f);
    }
}

/* Every move out of every listed cell, worked out once. */
__global__ void k_edges(const unsigned char* mask, const unsigned char* flags,
                        const int* list, const int* slot, int count,
                        int* to, float* weight, unsigned char* degree, Params p) {
    int sx = p.sx, sy = p.sy, sz = p.sz;
    int k = blockIdx.x * blockDim.x + threadIdx.x;
    if (k >= count) {
        return;
    }
    degree[k] = 0;
    int i = list[k];
    int x = i % sx;
    int rest = i / sx;
    int z = rest % sz;
    int y = rest / sz;
    /* A one-cell skirt is left alone: its neighbours lie outside the box, so any cost it
       computed would be a claim about a route nobody can see. */
    if (x < 1 || z < 1 || x >= sx - 1 || z >= sz - 1 || y < 1 || y >= sy - 2) {
        return;
    }

    Moves moves;
    moves.slot = slot;
    moves.to = to;
    moves.weight = weight;
    moves.count = count;
    moves.k = k;
    moves.found = 0;
    float wade = (flags[i] & SK_FLUID) ? p.fluidCost : 0.0f;

    if (p.gait == GAIT_SWIM) {
        sk_swimMoves(mask, p, x, y, z, moves);
    } else {
        if (mask[i] & M_WALK) {
            sk_walkMoves(mask, p, x, y, z, wade, moves);
        }
        if (p.gait == GAIT_LEAP) {
            sk_leapMoves(mask, p, x, y, z, wade, moves);
        } else if (p.gait == GAIT_CLIMB) {
            sk_climbMoves(mask, p, x, y, z, wade, moves);
        }
    }
    degree[k] = (unsigned char) moves.found;
}

__global__ void k_relax(const int* to, const float* weight, const unsigned char* degree,
                        float* cost, int* next, int count, int* changed) {
    int k = blockIdx.x * blockDim.x + threadIdx.x;
    if (k >= count) {
        return;
    }
    float held = cost[k];
    float best = held;
    int bestNext = -1;
    int moves = degree[k];
    for (int e = 0; e < moves; e++) {
        int there = to[e * count + k];
        float candidate = cost[there] + weight[e * count + k];
        if (candidate < best) {
            best = candidate;
            bestNext = there;
        }
    }
    if (bestNext >= 0 && best < held - 1.0e-4f) {
        /* Written by this thread only, cost before next: anyone reading the pair mid-update
           sees at worst a stale next, and a stale next is still strictly cheaper. */
        cost[k] = best;
        next[k] = bestNext;
        *changed = 1;
    }
}

/* Back from the list to the box, which is the shape the caller reads. */
__global__ void k_scatter(const int* list, const float* cost, const int* next, int count,
                          float* boxCost, int* boxNext) {
    int k = blockIdx.x * blockDim.x + threadIdx.x;
    if (k < count) {
        int i = list[k];
        int there = next[k];
        boxCost[i] = cost[k];
        boxNext[i] = there < 0 ? -1 : list[there];
    }
}

/* ------------------------------------------------------------------------------------- */

struct Ctx {
    int ready;
    size_t capacity;      /* cells the buffers can hold */
    int seedCapacity;
    unsigned char* dFlags;
    unsigned char* dMask;
    float* dCost;
    int* dNext;
    int* dList;           /* cells this gait can be in, packed */
    int* dSlot;           /* and back: cell to position in the list */
    size_t listCapacity;  /* cells the per-cell buffers can hold */
    size_t edgeCapacity;  /* moves the edge table can hold */
    int* dTo;
    float* dWeight;
    unsigned char* dDegree;
    float* dListCost;
    int* dListNext;
    int* dSeeds;
    int* dChanged;
    char device[256];
};

static Ctx g_ctx;

static void sk_freeGrids(void) {
    if (g_ctx.dFlags) { cudaFree(g_ctx.dFlags); g_ctx.dFlags = 0; }
    if (g_ctx.dMask)  { cudaFree(g_ctx.dMask);  g_ctx.dMask = 0; }
    if (g_ctx.dCost)  { cudaFree(g_ctx.dCost);  g_ctx.dCost = 0; }
    if (g_ctx.dNext)  { cudaFree(g_ctx.dNext);  g_ctx.dNext = 0; }
    if (g_ctx.dList)  { cudaFree(g_ctx.dList);  g_ctx.dList = 0; }
    if (g_ctx.dSlot)  { cudaFree(g_ctx.dSlot);  g_ctx.dSlot = 0; }
    g_ctx.capacity = 0;
}

static void sk_freeList(void) {
    if (g_ctx.dDegree)   { cudaFree(g_ctx.dDegree);   g_ctx.dDegree = 0; }
    if (g_ctx.dListCost) { cudaFree(g_ctx.dListCost); g_ctx.dListCost = 0; }
    if (g_ctx.dListNext) { cudaFree(g_ctx.dListNext); g_ctx.dListNext = 0; }
    g_ctx.listCapacity = 0;
}

static void sk_freeEdges(void) {
    if (g_ctx.dTo)     { cudaFree(g_ctx.dTo);     g_ctx.dTo = 0; }
    if (g_ctx.dWeight) { cudaFree(g_ctx.dWeight); g_ctx.dWeight = 0; }
    g_ctx.edgeCapacity = 0;
}

/* Room for this many cells with this many moves each. How many there are is only
   known once the terrain is on the device, so this is asked mid-solve; the slack is there so
   that somebody digging does not reallocate it every time. */
static int sk_reserveList(size_t count, size_t movesEach) {
    if (count > g_ctx.listCapacity) {
        size_t room = count + count / 4;
        sk_freeList();
        if (cudaMalloc((void**) &g_ctx.dDegree, room) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dListCost, room * sizeof(float)) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dListNext, room * sizeof(int)) != cudaSuccess) {
            sk_freeList();
            return SK_ERR_ALLOC;
        }
        g_ctx.listCapacity = room;
    }
    if (count * movesEach > g_ctx.edgeCapacity) {
        size_t room = (count + count / 4) * movesEach;
        sk_freeEdges();
        if (cudaMalloc((void**) &g_ctx.dTo, room * sizeof(int)) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dWeight, room * sizeof(float)) != cudaSuccess) {
            sk_freeEdges();
            return SK_ERR_ALLOC;
        }
        g_ctx.edgeCapacity = room;
    }
    return SK_OK;
}

static int sk_reserve(size_t cells, int seeds) {
    if (cells > g_ctx.capacity) {
        sk_freeGrids();
        if (cudaMalloc((void**) &g_ctx.dFlags, cells) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dMask, cells) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dCost, cells * sizeof(float)) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dNext, cells * sizeof(int)) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dList, cells * sizeof(int)) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dSlot, cells * sizeof(int)) != cudaSuccess) {
            sk_freeGrids();
            return SK_ERR_ALLOC;
        }
        g_ctx.capacity = cells;
    }
    if (seeds > g_ctx.seedCapacity) {
        if (g_ctx.dSeeds) { cudaFree(g_ctx.dSeeds); g_ctx.dSeeds = 0; }
        if (cudaMalloc((void**) &g_ctx.dSeeds, (size_t) seeds * sizeof(int)) != cudaSuccess) {
            g_ctx.seedCapacity = 0;
            return SK_ERR_ALLOC;
        }
        g_ctx.seedCapacity = seeds;
    }
    return SK_OK;
}

extern "C" __declspec(dllexport) int skull_flow_init(void) {
    int count = 0;
    if (cudaGetDeviceCount(&count) != cudaSuccess || count <= 0) {
        return SK_ERR_NO_DEVICE;
    }
    if (cudaSetDevice(0) != cudaSuccess) {
        return SK_ERR_NO_DEVICE;
    }
    cudaDeviceProp prop;
    if (cudaGetDeviceProperties(&prop, 0) == cudaSuccess) {
        strncpy(g_ctx.device, prop.name, sizeof(g_ctx.device) - 1);
        g_ctx.device[sizeof(g_ctx.device) - 1] = 0;
    }
    if (cudaMemcpyToSymbol(c_jump, H_JUMP, sizeof(H_JUMP)) != cudaSuccess) {
        return SK_ERR_ALLOC;
    }
    if (!g_ctx.dChanged
            && cudaMalloc((void**) &g_ctx.dChanged, sizeof(int)) != cudaSuccess) {
        return SK_ERR_ALLOC;
    }
    g_ctx.ready = 1;
    return SK_OK;
}

extern "C" __declspec(dllexport) int skull_flow_device(char* out, int len) {
    if (!out || len <= 0) {
        return SK_ERR_ARGS;
    }
    strncpy(out, g_ctx.device, (size_t) len - 1);
    out[len - 1] = 0;
    return SK_OK;
}

/*
 * Solves one field for one way of moving. Returns the number of relaxation passes taken, or a
 * negative SK_ERR_*.
 *
 * `watchers` is who a STEALTH field hides from, six floats each: eye, then unit gaze, in box
 * coordinates. `rules` is the RULE_* array; its length is passed so that a library and a
 * caller from different builds refuse each other instead of misreading each other.
 */
extern "C" __declspec(dllexport) int skull_flow_solve_gait(
        const unsigned char* flags, int sx, int sy, int sz, int gait,
        const int* seeds, int seedCount,
        const float* watchers, int watcherCount,
        const float* rules, int ruleCount,
        float* costOut, int* nextOut) {

    if (!g_ctx.ready) {
        return SK_ERR_NOT_READY;
    }
    if (sx < 8 || sy < 4 || sz < 8 || seedCount <= 0 || !flags || !seeds
            || !costOut || !nextOut || gait < 0 || gait >= GAIT_COUNT
            || !rules || ruleCount != RULE_COUNT || rules[RULE_MAX_PASSES] < 1.0f
            || watcherCount < 0 || (watcherCount > 0 && !watchers)) {
        return SK_ERR_ARGS;
    }
    int maxIters = (int) rules[RULE_MAX_PASSES];
    size_t cells = (size_t) sx * (size_t) sy * (size_t) sz;
    int reserved = sk_reserve(cells, seedCount);
    if (reserved != SK_OK) {
        return reserved;
    }

    if (cudaMemcpy(g_ctx.dFlags, flags, cells, cudaMemcpyHostToDevice) != cudaSuccess
            || cudaMemcpy(g_ctx.dSeeds, seeds, (size_t) seedCount * sizeof(int),
                          cudaMemcpyHostToDevice) != cudaSuccess) {
        return SK_ERR_LAUNCH;
    }

    int n = (int) cells;
    int threads = 256;
    int blocks = (n + threads - 1) / threads;
    int seedBlocks = (seedCount + threads - 1) / threads;

    Params p;
    p.sx = sx; p.sy = sy; p.sz = sz;
    p.gait = gait;
    p.maxDrop = (int) rules[RULE_MAX_DROP];
    p.fallCost = rules[RULE_FALL_COST];
    p.jumpCost = rules[RULE_JUMP_COST];
    p.fluidCost = rules[RULE_FLUID_COST];
    p.maxJumpSpan = rules[RULE_JUMP_SPAN];
    p.climbCost = rules[RULE_CLIMB_COST];
    p.alongCost = rules[RULE_ALONG_COST];
    p.letGoCost = rules[RULE_LETGO_COST];
    p.letGoDrop = (int) rules[RULE_LETGO_DROP];
    p.viewCost = rules[RULE_VIEW_COST];
    p.viewCos = rules[RULE_VIEW_COS];
    p.viewRange = rules[RULE_VIEW_RANGE];
    p.watchers = watcherCount < MAX_WATCHERS ? watcherCount : MAX_WATCHERS;
    for (int w = 0; w < p.watchers; w++) {
        for (int c = 0; c < 6; c++) {
            p.watcher[w][c] = watchers[w * 6 + c];
        }
    }

    /* Which cells exist at all for something that moves this way. */
    unsigned int kind = gait == GAIT_SWIM ? M_SWIM
            : gait == GAIT_CLIMB ? (M_WALK | M_HOLD) : M_WALK;

    k_mask<<<blocks, threads>>>(g_ctx.dFlags, g_ctx.dMask, sx, sy, sz,
                                rules[RULE_CEILINGS] != 0.0f ? 1 : 0);
    k_seed<<<blocks, threads>>>(g_ctx.dCost, g_ctx.dNext, n);

    int count = 0;
    if (cudaMemset(g_ctx.dChanged, 0, sizeof(int)) != cudaSuccess) {
        return SK_ERR_LAUNCH;
    }
    k_collect<<<blocks, threads>>>(g_ctx.dMask, kind, g_ctx.dList, g_ctx.dSlot, g_ctx.dChanged, n);
    if (cudaMemcpy(&count, g_ctx.dChanged, sizeof(int), cudaMemcpyDeviceToHost) != cudaSuccess) {
        return SK_ERR_LAUNCH;
    }

    int passes = 0;
    if (count > 0) {
        /* Eight ways to walk, or ten to swim. A Climber has those eight and nineteen of its
           own; a Runner has them and however many of the jumps its span allows at all. */
        size_t movesEach = gait == GAIT_SWIM ? 10 : gait == GAIT_CLIMB ? 8 + 19 : 8;
        for (int j = 0; gait == GAIT_LEAP && j < JUMP_COUNT; j++) {
            float dx = (float) H_JUMP[j][0], dz = (float) H_JUMP[j][1];
            if (sqrtf(dx * dx + dz * dz) <= p.maxJumpSpan + 1.0e-3f) {
                movesEach++;
            }
        }
        reserved = sk_reserveList((size_t) count, movesEach);
        if (reserved != SK_OK) {
            return reserved;
        }
        int listBlocks = (count + threads - 1) / threads;
        k_edges<<<listBlocks, threads>>>(g_ctx.dMask, g_ctx.dFlags, g_ctx.dList, g_ctx.dSlot,
                                         count, g_ctx.dTo, g_ctx.dWeight, g_ctx.dDegree, p);
        k_seed<<<listBlocks, threads>>>(g_ctx.dListCost, g_ctx.dListNext, count);
        k_pinSlot<<<seedBlocks, threads>>>(g_ctx.dMask, kind, g_ctx.dSlot, g_ctx.dListCost, n,
                                           g_ctx.dSeeds, seedCount);

        /* The changed flag is only read every few passes: the device-to-host copy costs more
           than the passes it would save, and overshooting by a few costs nothing. */
        const int checkEvery = 8;
        for (int iter = 0; iter < maxIters; iter += checkEvery) {
            if (cudaMemset(g_ctx.dChanged, 0, sizeof(int)) != cudaSuccess) {
                return SK_ERR_LAUNCH;
            }
            for (int s = 0; s < checkEvery; s++) {
                k_relax<<<listBlocks, threads>>>(g_ctx.dTo, g_ctx.dWeight, g_ctx.dDegree,
                                                 g_ctx.dListCost, g_ctx.dListNext, count,
                                                 g_ctx.dChanged);
                passes++;
            }
            int changed = 0;
            if (cudaMemcpy(&changed, g_ctx.dChanged, sizeof(int),
                           cudaMemcpyDeviceToHost) != cudaSuccess) {
                return SK_ERR_LAUNCH;
            }
            if (!changed) {
                break;
            }
        }
        k_scatter<<<listBlocks, threads>>>(g_ctx.dList, g_ctx.dListCost, g_ctx.dListNext, count,
                                           g_ctx.dCost, g_ctx.dNext);
    }
    k_pin<<<seedBlocks, threads>>>(g_ctx.dCost, n, g_ctx.dSeeds, seedCount);

    if (cudaDeviceSynchronize() != cudaSuccess) {
        return SK_ERR_LAUNCH;
    }
    if (cudaMemcpy(costOut, g_ctx.dCost, cells * sizeof(float),
                   cudaMemcpyDeviceToHost) != cudaSuccess
            || cudaMemcpy(nextOut, g_ctx.dNext, cells * sizeof(int),
                          cudaMemcpyDeviceToHost) != cudaSuccess) {
        return SK_ERR_LAUNCH;
    }
    return passes;
}

extern "C" __declspec(dllexport) void skull_flow_shutdown(void) {
    sk_freeGrids();
    sk_freeList();
    sk_freeEdges();
    if (g_ctx.dSeeds)   { cudaFree(g_ctx.dSeeds);   g_ctx.dSeeds = 0; }
    if (g_ctx.dChanged) { cudaFree(g_ctx.dChanged); g_ctx.dChanged = 0; }
    g_ctx.seedCapacity = 0;
    g_ctx.ready = 0;
}
