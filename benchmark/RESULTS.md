# SKULL ベンチマーク結果

サーバーの1ティックにかかった平均時間。50 ms を超えるとゲームが遅れ始める。
**CPU は、この Mod の経路探索を GPU なしで動かしたもの。バニラではない。**

| ゾンビ数 | CPU | GPU | 速さ | 50 ms を超えた割合 |
|---|---|---|---|---|
| 100 | 10.5 ms | **3.4 ms** | **3.1倍** | 2.3% → 0.0% |
| 200 | 18.8 ms | **5.7 ms** | **3.3倍** | 7.4% → 0.0% |
| 400 | 38.8 ms | **10.1 ms** | **3.8倍** | 17.4% → 0.0% |
| 600 | 57.4 ms | **12.7 ms** | **4.5倍** | 26.9% → 0.3% |
| 800 | 79.2 ms | **20.1 ms** | **3.9倍** | 60.3% → 0.8% |
| 1000 | 98.2 ms | **23.7 ms** | **4.1倍** | 93.4% → 1.5% |

Mod の標準設定（遠くのゾンビの AI を間引く。CPU と GPU の両方で有効）：

| ゾンビ数 | CPU | GPU | 速さ | 50 ms を超えた割合 |
|---|---|---|---|---|
| 400 | 18.3 ms | **7.9 ms** | **2.3倍** | 0.6% → 0.0% |
| 800 | 43.4 ms | **18.1 ms** | **2.4倍** | 25.9% → 0.1% |

## 応募用の英文

> Built a CUDA flow-field pathfinder for a Minecraft server mod. With 1,000 zombies chasing targets, mean server tick time fell from 98.2 ms to 23.7 ms (4.1x) compared with the same mod's per-agent A* on the CPU, and server-thread pathfinding time fell from 72.1 ms to 2.4 ms per tick (30x). RTX 4060 Laptop GPU, i7-12650H, AI throttling disabled.

> With the mod's default settings, mean tick time at 800 zombies fell from 43.4 ms to 18.1 ms (2.4x), and ticks over the 50 ms budget fell from 25.9% to 0.1%.

## 計測の条件

- RTX 4060 Laptop GPU、Core i7-12650H、RAM 16 GB、Windows 11。Minecraft 26.2 / Fabric、Java 25。
- 平らな床と柱、動き続ける標的4体、プレイヤー0人。各条件で CPU と GPU を交互に切り替え、1,495 ティックずつ。
- 最初の表は AI の間引きなし。ゾンビ数は負荷をかけるための数。
- 実際の地形、プレイヤーがいるサーバー、他の PC では測っていない。

`results/` が生データ、`code/` が計測に使ったコード。
