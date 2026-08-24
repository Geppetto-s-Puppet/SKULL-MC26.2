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
// Cell layout is (y * sz + z) * sx + x, so x is contiguous and a warp reads one cache line.

#include <cuda_runtime.h>
#include <math.h>
#include <string.h>

#define SK_SOLID   1u   /* blocksMotion: the body cannot be here */
#define SK_DANGER  2u   /* lava, fire, magma, cactus: treated as wall */
#define SK_FLUID   4u   /* water: passable, but charged for */

#define M_OPEN 1u       /* derived: a body cell */
#define M_WALK 2u       /* derived: somewhere the mob can stand */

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
                       int sx, int sy, int sz) {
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
        if (!(up & SK_SOLID) && !(up & SK_DANGER) && (down & SK_SOLID)) {
            m |= M_WALK;
        }
    }
    mask[i] = m;
}

__global__ void k_seed(float* cost, int* next, int n) {
    int i = blockIdx.x * blockDim.x + threadIdx.x;
    if (i < n) {
        cost[i] = SK_INF;
        next[i] = -1;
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

struct Params {
    int sx, sy, sz;
    int maxDrop;
    float fallCost;
    float jumpCost;
    float fluidCost;
    float maxJumpSpan;
};

/* Where a step in direction (dx,dz) actually lands: level, one up, or the first floor
   within the drop the mob will accept. Returns -1 if there is nowhere to put a foot. */
__device__ __forceinline__ int sk_landing(const unsigned char* mask, const Params p,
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
__device__ __forceinline__ bool sk_arcClear(const unsigned char* mask, const Params p,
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

__global__ void k_relax(const unsigned char* mask, const unsigned char* flags,
                        float* cost, int* next, Params p, int* changed) {
    int sx = p.sx, sy = p.sy, sz = p.sz;
    int n = sx * sy * sz;
    int i = blockIdx.x * blockDim.x + threadIdx.x;
    if (i >= n) {
        return;
    }
    if (!(mask[i] & M_WALK)) {
        return;
    }
    int x = i % sx;
    int rest = i / sx;
    int z = rest % sz;
    int y = rest / sz;
    /* A one-cell skirt is left alone: its neighbours lie outside the box, so any cost it
       computed would be a claim about a route nobody can see. */
    if (x < 1 || z < 1 || x >= sx - 1 || z >= sz - 1 || y < 1 || y >= sy - 2) {
        return;
    }

    float best = cost[i];
    int bestNext = next[i];
    float wade = (flags[i] & SK_FLUID) ? p.fluidCost : 0.0f;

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
        int ni = sk_idx(nx, ny, nz, sx, sz);
        float span = (dx && dz) ? 1.41421356f : 1.0f;
        float candidate = cost[ni] + span + extra + wade;
        if (candidate < best) {
            best = candidate;
            bestNext = ni;
        }
    }

    /* Jumping needs room to leave the ground at all. */
    if (mask[sk_idx(x, y + 1, z, sx, sz)] & M_OPEN) {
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
            int ni = sk_idx(nx, ny, nz, sx, sz);
            float candidate = cost[ni] + p.jumpCost * span + extra + wade;
            if (candidate < best) {
                best = candidate;
                bestNext = ni;
            }
        }
    }

    if (best < cost[i] - 1.0e-4f) {
        /* Written by this thread only, cost before next: anyone reading the pair mid-update
           sees at worst a stale next, and a stale next is still strictly cheaper. */
        cost[i] = best;
        next[i] = bestNext;
        *changed = 1;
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
    g_ctx.capacity = 0;
}

static int sk_reserve(size_t cells, int seeds) {
    if (cells > g_ctx.capacity) {
        sk_freeGrids();
        if (cudaMalloc((void**) &g_ctx.dFlags, cells) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dMask, cells) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dCost, cells * sizeof(float)) != cudaSuccess
                || cudaMalloc((void**) &g_ctx.dNext, cells * sizeof(int)) != cudaSuccess) {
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
 * Solves one field. Returns the number of relaxation passes taken, or a negative SK_ERR_*.
 */
extern "C" __declspec(dllexport) int skull_flow_solve(
        const unsigned char* flags, int sx, int sy, int sz,
        const int* seeds, int seedCount,
        float* costOut, int* nextOut,
        int maxDrop, int maxIters,
        float fallCost, float jumpCost, float fluidCost, float maxJumpSpan) {

    if (!g_ctx.ready) {
        return SK_ERR_NOT_READY;
    }
    if (sx < 8 || sy < 4 || sz < 8 || seedCount <= 0 || !flags || !seeds
            || !costOut || !nextOut || maxIters <= 0) {
        return SK_ERR_ARGS;
    }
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

    k_mask<<<blocks, threads>>>(g_ctx.dFlags, g_ctx.dMask, sx, sy, sz);
    k_seed<<<blocks, threads>>>(g_ctx.dCost, g_ctx.dNext, n);
    k_pin<<<(seedCount + threads - 1) / threads, threads>>>(g_ctx.dCost, n,
                                                           g_ctx.dSeeds, seedCount);

    Params p;
    p.sx = sx; p.sy = sy; p.sz = sz;
    p.maxDrop = maxDrop;
    p.fallCost = fallCost;
    p.jumpCost = jumpCost;
    p.fluidCost = fluidCost;
    p.maxJumpSpan = maxJumpSpan;

    int passes = 0;
    /* The changed flag is only read every few passes: the device-to-host copy costs more
       than the pass it would save, and overshooting by three passes costs nothing. */
    const int checkEvery = 4;
    for (int iter = 0; iter < maxIters; iter += checkEvery) {
        int zero = 0;
        cudaMemcpy(g_ctx.dChanged, &zero, sizeof(int), cudaMemcpyHostToDevice);
        for (int s = 0; s < checkEvery; s++) {
            k_relax<<<blocks, threads>>>(g_ctx.dMask, g_ctx.dFlags, g_ctx.dCost,
                                         g_ctx.dNext, p, g_ctx.dChanged);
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
    if (g_ctx.dSeeds)   { cudaFree(g_ctx.dSeeds);   g_ctx.dSeeds = 0; }
    if (g_ctx.dChanged) { cudaFree(g_ctx.dChanged); g_ctx.dChanged = 0; }
    g_ctx.seedCapacity = 0;
    g_ctx.ready = 0;
}
