# Vanilla zombies are way too easy!
これは、バニラの一部モブを「本気で殺しにくる敵」に置き換えるサーバーサイドMODです。
ゾンビの群れ全体に、一つの「地図」を渡して、その処理をGPUで高速化しています。
※CPUだけでも一応動きますが、RTX40以降を強く推奨します。

MC 26.2 / Java 25 / Fabric
RTX 4060 Laptop / i7-12650H

# Features:
- ネザーゲートを禁止。
- ハードコアモードを強制。
- 寝ても夜が飛ばせなくなる。
- ホットバー以外にインベントリ制限。
- 落下ダメージを受けると半日間鈍足状態。
- オーバーワールドの殆どのモブにスポーン制限がかかる。
- 道具と防具は7倍壊れやすい。ダイヤとネザライトは77倍。
- 食料に消費期限が追加され、腐ったものを食べると半日間毒状態。
- ゾンビたちが日光で燃えなくなり、経験値も腐肉もドロップしなくなる。
- ゾンビたちはプレイヤーだけでなく村人や動物などの友好モブも襲う。
- ゾンビの攻撃は無敵時間を無視する(囲まれると一瞬で削られる)。

| 種類 | 性質 |
|---|---|
| RUNNER | 脆くて敏捷。崖や段差をジャンプし、個体によっては死ぬ気で突っ込んでくる。 |
| CLIMBER | 鈍くて頑丈。壁を登り、天井を這い、落下ダメージを受けない。巡回してくる。 |
| FLANKER | 周囲の様子を見て、先回りしてきたり、待ち伏せしたり、圧をかけたりしてくる。 |
| DRAGGER | 遠距離からフックショットを放ち、群れの中へ引きずり込んでくる。 |
| STALKER | 静かで姿を消せて、ちょっと硬いブロックでも破壊してくる。 |
| HOUND | 群れで行動する、ゾンビ犬。役割分担して囲んでくる。 |
| LEECH | 水中に棲息する、無数の虫。すぐ陸にあがれば安全。 |

# Plans:
- 最初の20分は平和、を改良したい。
- 月の満ち欠けをイジって、ホードを発生させたい。
- 特殊個体だけが、満月じゃなくても壁を壊せるようにしたい。
- 音としゃがみ、を何かに活用したい。
- 松明が無限に燃え続けるのが嫌だけど、安直に消すと「難しい」から「煩わしい」になるだけ。

| 種類 | 性質 |
|---|---|
| SCREAMER | 特殊個体。基本は無害だが、ダメージが入ると叫んでホードを起こしてくる。友達と協力して、同時に殴って一瞬で殺すか、無視すればいい。 |
| CRAWLER | 通常個体。匍匐前進をしており、1マスの隙間を通れる、ちょっと物足りないけど、それだけ。HOUNDとの違いは、群れでスポーンしない点。 |
| ? | 巣をはるタイプの敵。巣を壊しにいく動機がほしい。 |
| ? | 空飛ぶ敵。 |
| SMOKER | 煙幕を焚いてくる敵。でもこれ、DRAGGERのイカ墨で代替できそう。他にもL4D2やGTFOからいろいろ参考にできないか、そのうち考える。 |

# Visuals:
<table>
  <tr>
    <td width="50%">
      <img src="benchmark/1-runner-charge.gif" alt="RUNNER charging" width="100%"><br>
      <b>死ぬ気でつっこんでくるRUNNER</b><br>
      高所にいる村人が突き落とすための一撃をくらう
    </td>
    <td width="50%">
      <img src="benchmark/2-runner-parkour.gif" alt="RUNNER parkour" width="100%"><br>
      <b>華麗にパルクールを決めてくるRUNNER</b><br>
      高低差のあるナナメジャンプや段飛ばしもする
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="benchmark/3-climber-tower.gif" alt="CLIMBER on a tower" width="100%"><br>
      <b>返しのついた塔を登ってくるCLIMBER</b><br>
      クモと違って、こっちは天井も気にせず迂回してくる
    </td>
    <td width="50%">
      <img src="benchmark/4-climber-platform.gif" alt="CLIMBER to a floating platform" width="100%"><br>
      <b>浮いた足場にもくるCLIMBER</b><br>
      直接は迫らずに、より高い場所によじ登ってから降下してくる
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="benchmark/5-leech-water.gif" alt="LEECH swarm in water" width="100%"><br>
      <b>水の中に逃げ込むと……</b><br>
      無数の小さな虫の群れに囲まれて、陸に上がるまでボコボコにされる
    </td>
    <td width="50%">
      <img src="benchmark/6-hound-flank.gif" alt="HOUND flanking" width="100%"><br>
      <b>移動する獲物の左右後方をマーク</b><br>
      ゾンビ犬の行動方針は、現実の狼の狩りを参考にしました
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="benchmark/7-golem-upset.gif" alt="Horde vs iron golem" width="100%"><br>
      <b>アイアンゴーレムへの大番狂わせ</b><br>
      タゲを取る係と、囲んで殺す係に動的に分かれて倒しています
    </td>
    <td width="50%">
      <img src="benchmark/8-dragger-hook.gif" alt="DRAGGER hook shot" width="100%"><br>
      <b>逃げようとした村人……</b><br>
      DRAGGERにフックショットを当てられ、群れの中にひきずりこまれています
    </td>
  </tr>
</table>

# Performance:
バニラのゾンビは1体ずつA*で道を探すせいで、大量にスポーンさせたときに重たくなります！
SKULLは群れ全体に1枚のフローフィールドを渡し、地図作りを殆どGPUに任せることで、
より賢くてこわ～い敵の追加と、バニラよりも軽量な処理を実現しています！
![1,000体のときの、1ティックごとの処理時間](benchmark/timeline_1000.png)

### Results (1,000 zombies)
| | CPU (A*) | GPU (フローフィールド) |
|---|---|---|
| 1ティックの平均 | 98.2 ms | 23.7 ms（約4倍速） |
| 道探しにかかる時間 | 72.1 ms | 約2.5 ms（約29倍速） |
| 1回の道の問い合わせ（中央値） | 490 µs | 1.9 µs |
| 50 ms を超えたティック | 93.4% | 1.5% |
※1ティックが50 msを超えるとラグります。CPUだけだと、1,000体でほぼ毎ティックラグります。
<table>
  <tr>
    <td width="50%"><img src="benchmark/tick_time.png" width="100%"></td>
    <td width="50%"><img src="benchmark/path_time.png" width="100%"></td>
  </tr>
  <tr>
    <td width="50%"><img src="benchmark/lag_share.png" width="100%"></td>
    <td width="50%"><img src="benchmark/lookup_latency.png" width="100%"></td>
  </tr>
</table>
![ゾンビの種類の組み合わせごとの比較](benchmark/scenarios.png)
詳しい条件と生データは[benchmark/RESULTS.md](benchmark/RESULTS.md)をご覧ください。

### How it works
ダイクストラ法は近い順に1マスずつ確定させるせいで、GPUが遊んでしまい、相性が悪いです。そのため、カオス緩和法を使います。
地図のバッファは完成を待たずに差し替えます。1秒(=50ms=20tick)ごとに更新しますが、ちょっとのモタつきやランダムネスは逆にゾンビっぽいです。
更新するときは、ブロックがアップデートした区画だけ読み直します。ただこれだと"一直線の逃走"で撒かれてしまうため、プレイヤーから14ブロック以内はCPUに切り替えます。