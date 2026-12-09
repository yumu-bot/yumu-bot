# SkillMania6 与 osumania_map_analyser 算法对比

> 对比对象
>
> - 本仓库：[SkillMania6.kt](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt)、[Skill6.kt](../src/main/java/com/now/nowbot/model/skill/Skill6.kt)、[SkillUtil.kt](../src/main/java/com/now/nowbot/util/SkillUtil.kt)、[Dan.kt](../src/main/java/com/now/nowbot/model/skill/Dan.kt)
> - 参考仓库：`/Users/siyuyuko/IdeaProjects/osumania_map_analyser`（下称"分析器"），核心代码在 `ManiaMapAnalyser by Leo_Black/js/`
>
> 目的：看清两边在"输入 → 分组 → 键型/技能 → 聚合 → 标定 → 输出"每一层的差异，区分**可以直接借鉴的结构性做法**与**不能照搬的 4K 专用拟合**。

---

## 0. 结论先行

| 维度 | SkillMania6 | 分析器的代表实现 | 主要差异 |
|---|---|---|---|
| 定位 | 多键数 mania 的"技能剖面"模型，输出 6 个技能值 + 段位 | 一组面向 4K/7K 的难度估算器，输出 star / dan 数值 / 标签 | 两者度量空间不同，绝对值不可直接比较 |
| 键数 | 1–18K，含 DP/EZ2AC/10K2S/9K9K | Azusa/Roxy/XDC1 仅 4K；Sunny 星数 K≤10；区间表 4/6/7K + 10K RC；Proj7k/Polaris 仅 7K | SkillMania6 键数覆盖明显更广 |
| 基本分析单位 | 41.7 ms 内的"action"链（同列冲突即切断） | 2 ms 行（Azusa）、25 ms 网格（XDC1）、逐音符（Sunny） | SkillMania6 的"和弦"定义粗得多 |
| 时间轴 | 外部 `clockRate` 直接除时间戳 | rate 归一化 + OD 固定/换算（Sunny 的 `x`、XDC1 固定 OD9） | SkillMania6 完全没有 OD 参与 |
| 长条 | 有独立的 shield/release/overlap/handLock/delayedTail 模型 | Azusa 忽略 LN 长度（只做 18% 门控）；Sunny/XDC1 有完整 LN 模型 | SkillMania6 比 Azusa 细，比 Sunny/XDC1 粗 |
| 手/指 | 静态 1–18K 指法表 + 5×5 手势加成矩阵 | 4K 二手二指（XDC1）、7K 七指耦合（Proj7k）、逐列 strain（Interlude） | SkillMania6 覆盖广，但耦合是"查表"而非物理量 |
| 聚合 | 5 s 窗口内取均值 → 0.85 衰减求和 → 每类幂拟合 | 分位数（q97/q90/q75/q50/top4%）+ 幂平均 + 密度/长度项 | SkillMania6 的窗口均值会稀释峰值，且无长度奖励 |
| 标定 | 每类曲线 `a·x^b` + Dan 查表 | 分块/同位素/岭回归/区间表 + 单调性守护 | SkillMania6 没有到难度刻度的全局标定 |
| 总分 | 6 技能排序后取第 2/3/4 名加权 | Sunny star / Azusa numeric / Etterna MSD 等各自口径 | SkillMania6 的 rating 刻意**丢弃最强项** |

一句话：**SkillMania6 是一个"多键数、逐动作、技能分解"的模型；分析器是一组"少键数、逐音符/逐网格、重标定"的模型。** 前者的优势是覆盖面与可解释性，后者的优势是时间分辨率、OD/rate 一致性和统计标定。

---

## 1. 两边各自是什么

### 1.1 分析器不是单一算法

分析器与难度相关的算法/模块（`docs/features/difficulty-estimation.md:23-31` 列了 9 个估算器；下表另加 Interlude 与 Etterna 参照）：

| 算法 | 作用域 | 核心思路 | 输出 |
|---|---|---|---|
| Sunny | 4/6/7K RC+LN，星数支持 K≤10 | osu!mania SR 的逐音符 strain（Jbar/Pbar/Xbar/Abar/Rbar + 列交叉矩阵） | star + 区间表标签 |
| Azusa | 4K RC（LN ratio ≤ 0.18，≥80 notes） | 5 条技能 strain（speed/stamina/chord/tech/jack）+ 分位数聚合 + 两级标定 | numeric 0–20 + 标签 |
| Roxy | 4K RC（同门控） | 7 条结构 stream + 分位数/段落聚合 + isotonic + 岭回归元校准 | numeric + 标签 |
| Polaris | 7K 标签面 | Sunny 基线 + 行为数据拟合的 `B(level)+R(level)·f(rate)+H(lnRatio)` 修正 | 修标签，star 仍是 Sunny |
| XDC1 | 4K RC+LN | 手指/手腕/抖动 + LN hold 代价 + 体力 + 98% 期望准确率聚合 | rating→dan 折线 |
| Proj7k | 7K | 七指耦合、手部负荷、阈值求解 | star/level |
| Interlude | 逐列 strain（K 3–10） | 每列 J/SL/SR → burst/stamina 半衰期 → 加权整体 | star |
| Daniel / Companella | 4K | 改进 SR / ONNX 元模型 | dan / numeric |
| Etterna(MinaCalc) | 4K/7K | 外部 MSD WASM | 7 个 skillset + Overall |

因此"参考分析器的算法"不能只盯着一个文件。与 SkillMania6 最有对照价值的是四层：

1. **Sunny**：逐音符、带 OD/rate 的 strain 模型（`js/rework/sunnyAlgorithm.js`）。
2. **Azusa**：显式技能维度 + 分位数聚合（`js/estimator/azusaEstimator.js`）。
3. **XDC1 / Proj7k**：手/手指物理模型（`js/estimator/xdc1Estimator.js`、`js/estimator/proj7k/engine.js`）。
4. **Interlude**：每列（指）独立 burst/stamina（`js/interlude/strain.js`）。

### 1.2 SkillMania6 的管线

```
hitObjects → 按 (column, startTime) 排序
  → objectsToActions：41.7 ms 内、且同列不重复的"action 链"
  → batchToAction：每列映射到 (Hand, Finger)，短 LN 视作 rice
  → actionsToNoteData：相邻 action 对，计算 13 种 NoteType 的增量
  → groupingNoteData：按 5 s 窗口求均值
  → noteDataToSubValue：13 类各自 0.85 衰减聚合 + a·x^b 拟合
  → skills：把 13 类合成 6 个技能
  → rating / dan：Dan 表 + SkillUtil 加权
```

对应代码：分组 [SkillMania6.kt:365-431](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L365-L431)，逐对计算 [SkillMania6.kt:551-680](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L551-L680)，窗口聚合 [SkillMania6.kt:473-549](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L473-L549)，技能合成 [SkillMania6.kt:912-940](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L912-L940)。

---

## 2. 先强调：三套刻度不能混用

- SkillMania6 的 `bases/skills` 是**自定义无量纲单位**，由 `curve.fit` 的 `a`、`b` 和 `aggregate` 的衰减常数共同决定；它没有"1 星 = 多少"的外部锚点。
- 分析器的 `star` 是 osu! SR 口径（Sunny 内部还会 `rescaleHigh`、乘 0.975）；`numericDifficulty` 是 Reform 段位刻度（-2~20）；Etterna 的 MSD 又是另一套。
- 因此只能比较**结构与行为**（峰值是否保留、OD 是否参与、LN 怎么算、聚合是否饱和），不能拿 `SkillMania6.skills[0]` 去和 `Azusa numeric` 比大小。

---

## 3. 输入、时间轴与 OD

| 项目 | SkillMania6 | 分析器 |
|---|---|---|
| rate | `OsuBeatmapAttributes.clockRate` 直接把 `startTime/endTime/beatLength` 除以 rate（[OsuBeatmapAttributes.kt:21-37](../src/main/java/com/now/nowbot/model/beatmapParse/parse/OsuBeatmapAttributes.kt#L21-L37)） | Sunny：`h = floor(h / speedRate)` 后按 1.0x 分析（`sunnyAlgorithm.js:163-166`）；Azusa：taps 乘 `1/speedRate`，行容差同步缩放（`azusaEstimator.js:843-856`）；XDC1 同理 |
| OD | **完全不参与**。所有阈值都是固定 ms | Sunny：`x = min(0.3·√((64.5-⌈3·OD⌉)/500), 0.6·(x-0.09)+0.09)`（`sunnyAlgorithm.js:150-159`），直接影响 Jbar/Pbar/Xbar；XDC1：固定 OD9 判定窗（`hitWindowUnit()`） |
| 时间分辨率 | 整数 ms；分组阈值 41.67 ms | Azusa 行容差 2 ms；XDC1 网格 25 ms、同列 10 ms 内合并；Proj7k 行容差 1 ms |
| 首尾处理 | `zipWithNext` 丢掉最后一组 | Sunny 有明确的 `T = maxHead/maxTail + 1` 与首尾 gap 处理 |
| 无效输入 | 不返回错误；空谱面得到 13 个 0 的 `bases`（`groupingNoteData` 返回空，`maxOfOrNull` 为 null） | 各估算器有 `status`、`UnsupportedKeys`、`UnsupportedLN`、`TooShort` 等显式错误 |

**影响**：rate 这一层两边等价（都是压缩时间轴后按固定 ms 阈值分析），但 OD 这一层 SkillMania6 缺失。对 LN 谱，OD 会改变可用的 release 窗口和"短 LN 当 rice"的判定；分析器的 XDC1 用固定 OD9 至少保证了口径一致，Sunny 则把 OD 真正做进 strain。SkillMania6 的 `frac12 = 27.78 ms` 短 LN 阈值与 OD 无关，同一个谱在 OD 4 和 OD 9 下会得到相同的 LN/rice 分类。

---

## 4. 分组（行/和弦）模型

### 4.1 两边的定义

- **SkillMania6**：`objectsToActions` 从排序后的音符流扫描，当前 batch 满足两个条件就继续收：
  - 新音符的列没有在 batch 里出现过；
  - 与 batch 最后一个音符的间隔 ≤ `frac8 = 1000/24 ≈ 41.67 ms`。

  一旦同列重复或超时，就切断并 `batchToAction`。因此一个 batch 是**"链式"**的：0、40、80 ms 三个不同列的音符会进入同一个 batch，即使总跨度 80 ms（[SkillMania6.kt:374-398](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L374-L398)）。
- **分析器**：
  - Azusa：所有音符先排序，`annotateRows(taps, 2 ms)` 把 2 ms 内的音符算作同一行；LN 头也作为 tap 进入，LN 长度被忽略（`azusaEstimator.js:283-322`）。
  - XDC1：25 ms 网格上做窗口积分，同列 10 ms 内的重复先合并（`xdc1Estimator.js:1048-1049`）。
  - Sunny：`getCorners` 生成 0/±499/±501/±1000 的角点集合，在连续时间上做 strain（`sunnyAlgorithm.js:228-323`）。

### 4.2 后果

1. **flam/滚键被当成和弦**。两个相隔 20–40 ms 的音符在分析器里是两行（Azusa 的 2 ms 或者 XDC1 的 25 ms 网格也会区分），在 SkillMania6 里会合成一个 chord，`chordBonus` 从 f(1)=0.5 直接跳到 f(2)=2.40。这会系统性放大快速交替/微错位谱的 chord 分量。
2. **batch 可以比真实和弦长**。41.67 ms 是"相邻间隔"而不是"相对行首的容差"，所以 3 个、4 个不同列的音符可以连成很长的 batch，`chord` 等于 batch 的音符数，而 `calculateChord` 又对 `chord == totalKey` 做 0.8 的满键折扣。快速 4K 滚键（例如 1/16 @ 360 BPM ≈ 41.7 ms）恰好落在边界上，行为不稳定。
3. **最后一组被丢弃**。`actionsToNoteData` 用 `actions.zipWithNext { it, after -> ... }`，返回长度是 `actions.size - 1`；最后一个 action 不产生任何 NoteData（[SkillMania6.kt:556-572](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L556-L572)）。分析器的 Sunny 会把最后一个音符纳入 `T` 和聚合。

---

## 5. 技能维度对照

### 5.1 SkillMania6 的 13 类 → 6 技能

| 6 技能 | 组成 | 代码 |
|---|---|---|
| rice (RC) | STREAM + BRACKET + JACK | [SkillMania6.kt:924-931](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L924-L931) |
| stamina (ST) | FATIGUE | 同上 |
| speed (SP) | TRILL + BURST | 同上 |
| long note (LN) | RELEASE + SHIELD + REVERSE_SHIELD | 同上 |
| coordination (CO) | HAND_LOCK + OVERLAP | 同上 |
| precision (PR) | GRACE + DELAYED_TAIL | 同上 |

13 类的含义与拟合参数在 [SkillMania6.kt:433-471](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L433-L471)。

### 5.2 分析器的技能轴

- **Azusa**：speed / stamina / chord / tech / jack 五条 per-note strain，各自用 4 个衰减窗（140/280/560/980 ms）加权，再用 `localPower = 2.15` 的幂平均融合成 local（`azusaEstimator.js:346-479`、`15-30`）。它的"技能"是**应变来源**，不是"键型"。
- **Sunny**：没有技能向量，只有 Jbar（同列 jack）、Pbar（stream/密度）、Xbar（列交叉）、Abar（anchor/手）、Rbar（LN release）等结构量，最后合成单一 star（`sunnyAlgorithm.js:568-724`）。
- **XDC1**：手指 repeat、手腕 stroke、jitter、LN hold、体力等物理量，最后按 98% 期望准确率做 `solveSkill`（`xdc1Estimator.js:672-1000`）。
- **Etterna**：7 个 MSD skillset（Stream/Jumpstream/Handstream/Stamina/JackSpeed/Chordjack/Technical）+ Overall（`js/ett/calc.js:21-36`）。
- **Interlude**：每列的 J（jack）、SL/SR（同手左右侧 stream），再做 per-finger burst/stamina（`js/interlude/noteDifficulty.js:52-120`、`js/interlude/strain.js:26-120`）。

### 5.3 关键差异

1. **SkillMania6 的"技能"是键型聚合，分析器的"技能"是 strain 来源。** 前者的 rice = stream+bracket+jack，后者的 speed 是 dtAny/dtHand 的函数；两者不是同一组基，不能逐项对齐。
2. **SkillMania6 的 stamina 不是"手部耐力"**。`data.fatigue = fatigueBefore·0.5^(dt/20s) + chordBonus` 是一个全局和弦累积器，所有列共享；`burst` 用同一个 `chordBonus`、只是半衰期 2 s（[SkillMania6.kt:669-676](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L669-L676)）。分析器的 stamina 是每手/每列的密度或衰减（Azusa 的 d250/d500、Roxy 的 `handStamina[h]`、Interlude 的 per-finger `strainStamina`）。
3. **SkillMania6 没有真正的"tech"轴**。分析器用 rhythm chaos、列移动、entropy、anchor、jitter 等刻画 tech；SkillMania6 的 tech 信息主要散在 `grace`（和弦内时间差）和 `trill`（换手）里。
4. **SkillMania6 的 precision 不含 OD**。`grace`/`delayedTail` 是固定 ms 的 `exponent` 函数；分析器的 XDC1 用固定 OD9 判定窗，Sunny 用 OD→x 进入 strain。

### 5.4 13 类与分析器结构量的近似对应

| SkillMania6 NoteType | 语义 | 分析器中最接近的量 |
|---|---|---|
| STREAM | 异手/异列、固定时间窗的交替 | Sunny Pbar/Xbar；Azusa `handStream`/`stream` |
| BRACKET | 两侧音符都比当前晚 > 20.83 ms | Azusa `chordInput`；Roxy `chordIn`；XDC1 stroke |
| JACK | 同列相邻 | Sunny Jbar；Azusa `jack`；XDC1 `repeatCost` |
| FATIGUE | 和弦奖励的 20 s 衰减累积 | Azusa/Roxy stamina；XDC1 `applyStamina`；Interlude `strainStamina` |
| TRILL | 异手且组合和弦数 > 2 | Sunny 列交叉；Interlude SL/SR；XDC1 `motionCost` |
| BURST | 和弦奖励的 2 s 衰减累积 | Roxy burst stream；XDC1 burst |
| RELEASE / SHIELD / REVERSE_SHIELD | LN 尾、LN 后、rice 后接 LN | Sunny Rbar/Pbar/lnSeq；XDC1 `holdCosts` |
| HAND_LOCK / OVERLAP | LN 与 tap、LN 与 LN 的交叉 | XDC1 hold cross；Proj7k held 矩阵 |
| GRACE / DELAYED_TAIL | 组内时间差、LN 尾差 | XDC1 jitter；Sunny CStep/CStepV2；OD 判定窗 |

这张表只表达"概念上最接近"，不表示数值可替换；例如 SkillMania6 的 `STREAM` 是成对时间差的 `exponent`，Sunny 的 Pbar 是整条谱面的 stream 密度积分。

---

## 6. 手/手指模型

### 6.1 SkillMania6

- `playStyle` 是一张按 `totalKey` 写死的 `List<Pair<Hand, Finger>>`（[SkillMania6.kt:94-360](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L94-L360)），覆盖 1/2/3/4/5/6/7/8/9/10/12/14/16/18K，并区分 IIDX 8K、DP 14/16、EZ2AC 14/16、10K8K/9K9K 等。
- 手指交互只有一张 5×5 上三角表 `gestureResults`（1.0–1.8），`getGestureBonus` 用 `max/min` 的三角索引（[SkillMania6.kt:48-67](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L48-L67)）；异手惩罚固定 0.5（[SkillMania6.kt:30-38](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L30-L38)）。
- 空格键的归属由 `spaceStyle` 决定：2 → 右手拇指、1 → 左手拇指、其它 → 双手（[SkillMania6.kt:86-92](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L86-L92)）。
- 未列出的键数（11/13/15/17K）统一回退为 `List(totalKey) { BOTH to INDEX }`（[SkillMania6.kt:359](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L359)），即所有列都是"双手食指"，手势/手惩罚全部退化。

### 6.2 分析器

- **Sunny**：用列交叉矩阵 `crossMatrix[K]`（K=0..10）描述相邻列的耦合，配合 anchor/手的使用率（`sunnyCore.js:15-27`）。
- **XDC1**：4K 下每只手只有两个"手指"（f=0/1），但区分 repeat（同指）、motion（跨指）、stroke（手腕扫弦）、jitter 等物理成本，并用 `solveSkill` 在 98% 期望准确率处求解（`xdc1Estimator.js:304-400`、`984-1010`）。
- **Proj7k**：7 指 `FINGER = [ring, mid, idx, thumb, idx, mid, ring]`，`pairCoupling` 给出 mid+ring / idx+mid / idx+ring / idx+thumb / thumb+other 的耦合系数，`kappaMatrix` 只在同一只手内生效（`proj7k/engine.js:117-167`）。这是"指法物理"做得最细的一个。
- **Interlude**：每列视作一根手指，per-finger burst/stamina 半衰期 1575 ms / 60000 ms，再做 per-hand max（`interlude/strain.js:8-120`）。

### 6.3 评价

SkillMania6 的**键数覆盖是它相对分析器最大的优势**：分析器没有一个算法能处理 14/16/18K 的 DP 谱。但它的手指耦合是"静态表 + 三角矩阵"，与分析器的"同手耦合系数/物理成本"相比：

- 没有区分拇指与其它手指的特殊性：`gestureResults` 虽然包含 THUMB 行，但没有 Proj7k 那种 thumb 耦合系数；
- 没有按列距/手距变化的耦合；
- 同手惩罚只有 0.5 一档，无法表达"同手相邻指"与"同手跨指"的差别；
- 11/13/15/17K 的退化映射会让这些谱的 CO 维度失真。

如果要保留多键数优势，建议把 `gestureResults` 换成"按 hand + 指距 + 拇指"参数化的耦合函数，而不是只扩大查表。

---

## 7. LN 处理

### 7.1 SkillMania6 的 LN 模型

- 判定：`hit.type != CIRCLE && (endTime - startTime) > frac12 (27.78 ms)` 才算 LN，否则按 rice（[SkillMania6.kt:403-420](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L403-L420)）。
- 对已按住的 LN（`legacy`）：
  - 当前是 rice：`handLock += bonus · √(approach(endDelta, frac2) · approach(startDelta, frac2))`，其中 `endDelta = LN.end - tap.start`、`startDelta = tap.start - LN.start`，只有 tap 落在 LN 内部才计数（[SkillMania6.kt:738-750](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L738-L750)）。
  - 当前是 LN：仅当 `|Δcolumn| == 1` 且同手时算 `overlap`，把 press/release/change 三个 delta 的几何平均再 `toInt()` 后过 `exponent`；`release`/`delayedTail` 则对所有组合用 `aside.end - it.end` 计算（[SkillMania6.kt:751-771](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L751-L771)）。
- `legacy` 的清理条件：`endTime < minStartTime + frac16 (20.83 ms)` 或当前 batch 复用了该列（[SkillMania6.kt:560](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L560)）。也就是说，只有**在释放前至少 20.83 ms** 的按压才会看到这个 LN；刚好落在释放前 20 ms 内的 tap 会被提前移出 `legacy`，不再计入 handLock/overlap。

### 7.2 分析器的 LN 模型

- **Azusa**：`buildTapNotes` 只取 `noteStarts`，LN 长度完全不参与；只在入口用 `lnRatio > 0.18` 拒绝 LN 主导谱（`azusaEstimator.js:283-310`、`823-840`）。所以 Azusa 的 LN 能力**弱于** SkillMania6。
- **Sunny**：`lnSeq`、`tailSeq`、`keyUsage400`、`lnBodiesCountSparseRepresentation`、`Rbar`、`CStepV2` 共同建模 LN 头/尾/身体和 release，是完整的 LN SR 模型（`sunnyAlgorithm.js:324-436`、`568-724`）。
- **XDC1**：`holdCosts` 计算 LN 的 release/hold/cross 代价，乘 `LN_W·l^LN_X` 加到 strain（`xdc1Estimator.js:872-960`、`1080-1100`）。
- **Interlude**：hold 头作为可弹音符，body 用 `NoteType.HOLDBODY` 跳过，不单独建模长度。

### 7.3 评价

SkillMania6 的 LN 建模在"分类丰富度"上超过 Azusa，但有几个结构性问题：

1. **同 chord 内 LN 的处理不对称**：`action.zipWithNext { a, b -> if (a.type == LN || b.type == LN) data.add(calculateAsideRelease(a, b)) }`，而 `calculateAsideRelease` 在 `aside.type != LN` 时直接返回空。所以 `(LN, rice)` 这一对不产生任何 release/overlap，只有 `(rice, LN)` 和 `(LN, LN)` 会算（[SkillMania6.kt:653-657](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L653-L657)、[SkillMania6.kt:727-731](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L727-L731)）。
2. **overlap 的截断**：`(pressDelta·releaseDelta·changeDelta)^(1/3)` 先 `toInt()` 再进 `exponent(frac2, 3·frac2)`，对 <1 ms 的项直接变 0，且整数截断会引入台阶（[SkillMania6.kt:756-766](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L756-L766)）。
3. **release 可能为负**：`aside.endTime - it.endTime` 在 LN 互相重叠时可能 ≤0，`exponent` 对负值返回 0，于是"重叠"被当作"没有 release"，这与 overlap 的语义重复/冲突。
4. **20.83 ms 的释放余量没有 OD 依据**：见 §7.1，刚好在释放前 20 ms 内的 tap 会被排除在 handLock 之外；这个余量与 OD、rate 都无关。
5. **LN body 不参与密度/耐力**：`legacy` 只关心头/尾，长 LN 在没有其它音符时只产生边界处的 shield/release/handLock，没有"持续按住"的身体负荷；分析器的 Sunny 用 `keyUsage400`/`lnBodiesCountSparseRepresentation`，XDC1 用 `holdCosts` 覆盖 hold 持续时间。

---

## 8. 聚合

### 8.1 SkillMania6

```
每个 action 对 → NoteData（13 维）
每 5 s 窗口：对窗口内所有 NoteData 逐维求和，再除以条数（均值）
每个 NoteType：对所有窗口的值做 0.85 衰减的降序加权和（约前 43 个窗口，≈215 s）
例外：BURST / FATIGUE 不做 0.85 聚合，而是取所有窗口的最大值
每个 NoteType：a · x^b（a、b 来自 curve.fit）
6 技能：sortAndSum（2 项 7:3，3 项 6:3:1）
rating：6 技能降序后 0.6·第2 + 0.4·第3 + 0.2·第4
```

代码：[SkillMania6.kt:501-549](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L501-L549)、[SkillMania6.kt:473-499](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L473-L499)、[Skill6.kt:127-166](../src/main/java/com/now/nowbot/model/skill/Skill6.kt#L127-L166)、[SkillUtil.kt:26-34](../src/main/java/com/now/nowbot/util/SkillUtil.kt#L26-L34)。

### 8.2 分析器

- **Azusa**：先对 5 条 per-note strain 分别取 q97/q90/q75/q50/tailMean/powerMean，再按 `0.52·peak + 0.26·sustain + 0.10·density + 0.08·mid + 0.04·length` 混合，`scaled = 0.82 + 0.43·raw`，再做 chordjack/midSpeed 修正（`azusaEstimator.js:481-562`）。
- **Roxy**：每条 stream 用 `0.30·q97 + 0.22·q90 + 0.18·tailTop4% + 0.15·q75 + 0.10·powerMean(2.4) + 0.05·q50`，再加 400 ms 段落峰值；`rawAgg = 0.80·weightedAgg + 0.20·sectionAgg`，取 `ln(1+rawAgg)` 后线性映射（`docs/roxy_algorithm.md` §8）。
- **Sunny**：按难度分位（C 加权）取 `0.25·(0.88·q93) + 0.20·(0.94·q83) + 0.55·weightedMean`，再乘长度阻尼 `totalNotes/(totalNotes+60)`、`rescaleHigh`、0.975（`sunnyAlgorithm.js:660-684`）。
- **Interlude**：把 strain 值排序后按 `w = 0.002 + x^4`（`x = max(0, (i + 2500 - n)/2500)`）加权，取 `(Σwv/Σw)^0.6 · 0.4056`（`interlude/difficulty.js:14-36`）。
- **XDC1**：25 ms 网格、每格权重、按 98% 期望准确率 `solveSkill`，再 `raw · n/(n+60) · 0.975 · RATING_SCALE`（`xdc1Estimator.js:1010-1020`）。

### 8.3 关键差异

1. **峰值保留**：分析器用 q97/q90/tailMean，能保留短时爆发；SkillMania6 先做 5 s 窗口**均值**，同一窗口里 1 个 16 分爆发和 20 个慢音符会被平均掉。虽然之后有 0.85 的降序衰减，但它作用在"窗口均值"上，无法恢复窗口内部的峰值。
2. **长度**：分析器普遍有显式长度项（Azusa 的 `lengthBoost`、Sunny/XDC1 的 `n/(n+60)`、Roxy 的 course/stamina），SkillMania6 只有 0.85 衰减的隐式饱和（约 43 个窗口后权重 <0.001），没有"越长越难"的正向项。
3. **密度**：Azusa 有 d250/d500 的 powerMean，Roxy 有 `nps1000/nps4000`，SkillMania6 没有独立密度项；`burst/fatigue` 本质上是 `chordBonus` 的累积，和 NPS 只是间接相关。
4. **rating 丢弃最强项**：`SkillUtil.getMapSkillRating` 取排序后的第 2/3/4 名（`sorted.getOrElse(1/2/3)`），第 1 名完全不参与。这会让"单一维度极强、其它维度一般"的谱（纯 jack、纯 LN）被系统性压低。分析器的 Sunny/Interlude 都是全量加权，没有这种设计。

---

## 9. 标定与输出

| 项目 | SkillMania6 | 分析器 |
|---|---|---|
| 每类拟合 | `NoteType.eval` 的 13 组 `[a,b]`，来自 curve.fit（注释里有链接） | Azusa 的 5 类权重、Roxy 的 stream 权重都是人工/拟合常数 |
| 全局标定 | 无 | Azusa：低/高两套 block + 84 点 isotonic；Roxy：isotonic + 岭回归 meta；XDC1：302 点 rating→dan 折线；Polaris：平滑修正 + 单调性守护 |
| 输出刻度 | 自定义技能值 + Dan 表（4K 用 DDMYTHICAL/UNDERJOY，≥5.5K 用 JINJIN） | star / numeric / 标签，三者有明确换算 |
| 单调性 | 未保证 | Polaris 在模块加载时强制 `Δg > 0`；Roxy/Azusa 的 isotonic 也保证单调 |
| 作用域门控 | 无（空谱、少音符、极端键数都可能出值） | 4K 门控、LN ratio 门控、minNotes、scope min/max |
| 图形 | `graphs` = 每 5 s 窗口的 13 维原始均值 | Sunny/Azusa 提供 per-note 曲线，XDC1 做 800 ms 平滑 |

**要点**：SkillMania6 的 `square` 拟合只保证"每一类内部"的单调，`sortAndSum` 和 Dan 查表是分段线性的；它没有"输入扰动下输出是否稳定"的约束。分析器的 Polaris 文档明确把"star→level 单调"和"rate→level 单调"作为构造性不变量（`docs/polaris_algorithm.md` §4），这是 SkillMania6 可以借鉴的工程做法。

---

## 10. 代码层面的可验证问题

以下问题按"是否影响结果"排序，均可在当前源码中直接核对。

| # | 位置 | 问题 | 影响 |
|---|---|---|---|
| 1 | [SkillMania6.kt:556](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L556) | `actions.zipWithNext` 丢弃最后一个 action | 谱面尾部（最后一组）不贡献任何技能值；短谱尤其明显 |
| 2 | [Skill6.kt:131-141](../src/main/java/com/now/nowbot/model/skill/Skill6.kt#L131-L141) | 4 项分支写成 `0.4·a + 0.3·b + 0.2·c + 0.1·c`，最后一项重复 `sorted[2]` | 目前只调用 2/3 项，属于潜伏 bug；一旦扩展就会错 |
| 3 | [SkillMania6.kt:790-801](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L790-L801) | 注释写"f(1)=1.0, f(6)=1.5"，实际 `f(1)=0.5`、`f(4)≈4.41`、`f(6)≈5.62` | 文档/校准意图与代码不一致；chordBonus 量级远大于注释 |
| 4 | [SkillMania6.kt:374-390](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L374-L390) | 41.67 ms 链式分组会把 flam/滚键合成 chord；`chord` 可大于真实同时按键数 | 放大 chord/trill，改变 `chordBonus` 与 `calculateChord` 的满键折扣 |
| 5 | [SkillMania6.kt:594-615](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L594-L615) | 同列 jack 只在"相邻 action"里找；`1-2-1` 这种跨一个 action 的同列重复不会被第一个 1 捕获 | 漏算跨行 jack；分析器的 `lastByColumn` 能捕获 |
| 6 | [SkillMania6.kt:622-645](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L622-L645) | `itAfter != null` 时完全跳过 left/right aside 的 stream/trill | 下一组同列有音符时，其它列的换手/协调信息丢失 |
| 7 | [SkillMania6.kt:653-657](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L653-L657)、[SkillMania6.kt:727-731](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L727-L731) | `(LN, rice)` 对不产生 release（`aside.type != LN` 提前返回） | 同 chord 内 LN→tap 的释放代价不对称地丢失 |
| 8 | [SkillMania6.kt:756-766](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L756-L766) | `pow(1/3).toInt()` 截断后再 `exponent` | overlap 对 <1 ms 的项归零，整数台阶；`changeDelta <= 0` 直接 0 |
| 9 | [SkillMania6.kt:769-770](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L769-L770) | `release`/`delayedTail` 用 `aside.end - it.end`，重叠时可能为负 | `exponent` 返回 0，"重叠"被当作无释放 |
| 10 | [SkillMania6.kt:501-549](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L501-L549) | 5 s 窗口先求均值；空窗口补 0 | 窗口内峰值被稀释；无长度奖励；窗口按绝对时间 `time/5000` 切，首尾可能不对齐 |
| 11 | [SkillMania6.kt:669-676](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L669-L676) | `fatigue`/`burst` 都是全局 `chordBonus` 累积，仅半衰期不同 | "stamina"不是手部耐力；与 `burst` 高度共线 |
| 12 | [SkillMania6.kt:359](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L359) | 11/13/15/17K 回退为所有列 `BOTH to INDEX` | 这些键数的 CO/ST 维度失真，且无警告 |
| 13 | [SkillUtil.kt:26-34](../src/main/java/com/now/nowbot/util/SkillUtil.kt#L26-L34) | rating 取第 2/3/4 名，丢弃第 1 名 | 单维极强的谱被压低；与 `sortAndSum` 的"降序加权"语义不一致 |
| 14 | [Dan.kt:88-98](../src/main/java/com/now/nowbot/model/skill/Dan.kt#L88-L98) | `cs >= 5.5` 一律用 7K 的 JinJin 表 | 8K/9K/10K/14K+ 也按 7K 段位映射 |
| 15 | [SkillMania6.kt:16](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L16) | 构造函数没有 OD 参数；只有外部 `clockRate` | 同谱不同 OD 得到相同结果；LN/rice 阈值固定 |
| 16 | [SkillMania6.kt:660-666](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L660-L666) | 全局 grace 与 per-pair grace 都加到 `GRACE` | 和弦内多次 grace 可能重复计入 |

> 说明：第 3 条不是"错误"，而是注释/校准漂移；第 10–11 条是模型选择，不一定是 bug，但会直接决定"峰值/耐力"的行为。

---

## 11. 如果要向分析器靠拢：优先级建议

### P0：先修正确性（不改模型也能受益）

1. 处理最后一个 action（`zipWithNext` 改为显式循环，最后一组用空的 `after` 计算）。
2. 修 `sortAndSum` 的 4 项分支；补单元测试覆盖 1/2/3/4 项。
3. 把 `calculateChord` 的注释与实现对齐；如果本意是 f(1)=1、f(6)=1.5，需要重新定义 B/K 并重跑全部拟合常数。
4. 明确"chord"的定义：如果要按真实同时按键，容差应从 41.67 ms 降到 2–10 ms（或按 OD/分拍缩放）；如果要保留"链式"语义，至少把 `chord` 与 `batch` 长度解耦，并对 flam 单独建模。
5. 修同 chord 内 LN 的不对称、`toInt()` 截断、负 release。
6. 用 per-column `lastTime` 替代"只看相邻 action"的 jack 查找。

### P1：把聚合从"窗口均值"升级为"逐音符 + 分位数"

最小改动方案：

- 保留 `actionsToNoteData` 的输出，不急着做 5 s 均值；
- 对每个 NoteType 维护 `DoubleArray` 的 per-action 序列；
- 用 `q97/q90/q75/q50/tailMean/powerMean` 替代 `aggregate(0.85)`；
- 加长度项 `min(cap, (n/ref)^exp)` 和密度项（如 `log1p(nps)`）；
- 这样能保留峰值，且与分析器的 Azusa/Roxy 聚合方式同构，便于横向对照。

参考实现：`azusaEstimator.js:481-562` 的 `summarize`、`roxyEstimator.js` 的 `A` 聚合、`sunnyAlgorithm.js:660-684` 的分位混合。

### P2：补 OD、rate、手/指与 LN

1. **OD**：给 `SkillMania6` 增加 `od` 参数，用 OD 推判定窗；至少让 `frac12`（LN/rice 阈值）和 `delayedTail`/`grace` 的标准时间随 OD 缩放，或像 XDC1 一样固定 OD9 并明确写出。
2. **手部耐力**：把 `fatigue` 拆成 per-hand 或 per-finger 状态，输入用 `dtHand`/`dtFinger` 与密度，而不是全局 `chordBonus`。
3. **手指耦合**：用 `pairCoupling` 式的同手指距函数替代 5×5 三角表；对 10K/12K 的拇指列单独处理；对 11/13/15/17K 至少给出"未知布局"的警告或回退策略。
4. **LN**：修同 chord 内 `(LN, rice)` 的不对称；把 20.83 ms 的释放余量改成按 OD/rate 的规则；把 LN body 按持续时间计入密度/耐力，而不是只算头尾。

参考实现：`xdc1Estimator.js` 的 `holdCosts`/`repeatCost`/`techniqueStrain`，`proj7k/engine.js` 的 `preprocess`（held 矩阵）、`kappaMatrix`，`sunnyAlgorithm.js` 的 `lnSeq`/`Rbar`。

### P3：标定与工程化

1. **全局标定**：目前 `bases` 经 `a·x^b` 后直接进 Dan 表；可以学 Azusa 做一层 isotonic（PAVA）或分块映射，把 6 技能映射到统一的 dan 刻度，并用单调性约束防倒挂。
2. **作用域门控**：像 Azusa/Roxy 一样对空谱、<80 notes、异常键数、极端 LN ratio 返回显式错误，而不是输出无意义值。
3. **基准与回归**：分析器有 526 样本 benchmark、231k 谱面 corpus、行为数据（4.8M plays）和 golden 对比；SkillMania6 至少应建立固定谱面集的 golden 输出与消融（去掉某一类、改变聚合方式），否则每次调参都无法判断收益。
4. **输出语义**：把"技能剖面"与"难度星数/段位"分开命名，避免调用方把 `skills[0]` 当成 star 使用。

---

## 12. 不建议照搬的部分

1. **4K/7K 专用门控**。分析器的 Azusa/Roxy/XDC1 都只支持 4K，Proj7k/Polaris 只支持 7K；SkillMania6 的多键数是核心资产，不应为了对齐而收窄。
2. **元模型融合**。Roxy 的岭回归、Azusa 的 Daniel/Sunny 参照融合、Mixed 的路由，都是围绕 4K RC 的 benchmark 调出来的；直接搬到多键数 skill 模型上会引入不可解释的耦合。
3. **过拟合常数**。Roxy 文档自己记录了 `corr_lowCj` 的 `beta/scale = -134` 和 issue #70；这类"训练集特化"的修正是反面教材，不应学。
4. **meta 输出与 star 混用**。分析器明确区分 `star`、`numericDifficulty`、`estDiff`；SkillMania6 目前把 `rating` 与 `skills` 混在一个结构里，迁移时要保持语义清晰。

---

## 13. 总结

- **SkillMania6 的差异化价值**：1–18K 全覆盖、13 类键型分解、6 技能剖面、LN 有独立模型。这些是分析器（4K/7K 为主）不具备的。
- **分析器值得借鉴的**：逐音符/逐列的时间分辨率、OD 与 rate 的一致性、分位数 + 幂平均的聚合、显式长度/密度项、全局标定与单调性守护、作用域门控与基准工程。
- **最值得先做的三件事**：
  1. 修 `zipWithNext` 丢尾、jack 跨 action 漏算、LN 同 chord 不对称这三个确定性问题；
  2. 把 5 s 窗口均值换成 per-action 序列 + 分位数聚合；
  3. 给 `SkillMania6` 加 OD 参数，并把 stamina 拆成 per-hand。

做到 1 + 2 后，SkillMania6 的"峰值保留"和"长度行为"会立即更接近分析器的 Azusa/Roxy；做到 3 后，LN 与 precision 维度才真正具备和 Sunny/XDC1 对比的基础。

---

## 附：关键常数速查

| 常数 | 值 | 位置 |
|---|---|---|
| `frac16` | 1000/48 ≈ 20.83 ms | [Skill6.kt:54](../src/main/java/com/now/nowbot/model/skill/Skill6.kt#L54) |
| `frac12` | 1000/36 ≈ 27.78 ms | 同上 |
| `frac8` | 1000/24 ≈ 41.67 ms | 同上 |
| `frac6` | 1000/18 ≈ 55.56 ms | 同上 |
| `frac4` | 1000/12 ≈ 83.33 ms | 同上 |
| `frac3` | 1000/9 ≈ 111.11 ms | 同上 |
| `frac2` | 1000/6 ≈ 166.67 ms | 同上 |
| `frac1` | 1000/3 ≈ 333.33 ms | 同上 |
| `calculateUnit` | 5000 ms | [Skill6.kt:63](../src/main/java/com/now/nowbot/model/skill/Skill6.kt#L63) |
| `B` | 0.176 | [SkillMania6.kt:946](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L946) |
| `K` | 0.5/ln(1+B) ≈ 3.084 | 同上 |
| `FATIGUE_RECOVERY_HALF_LIFE` | 20.0 s | [SkillMania6.kt:949](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L949) |
| `BURST_RECOVERY_HALF_LIFE` | 2.0 s | 同上 |
| `gestureResults` | 1.0–1.8 三角表 | [SkillMania6.kt:50-56](../src/main/java/com/now/nowbot/model/skill/SkillMania6.kt#L50-L56) |
