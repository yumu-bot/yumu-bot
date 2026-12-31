# Score Expression 使用手册

## 1. 快速开始

```cel
s.passed && s.pp >= 300.0 && s.acc >= 0.98 && m.star >= 5.0
```

每条规则最终必须返回 `bool`，用于判断一条成绩是否满足条件。

| 根变量 | 对象       | 用途 |
|--------|------------|------|
| `s`    | LazerScore | 成绩 |
| `m`    | Beatmap    | 谱面 |
| `u`    | MicroUser  | 玩家 |

**使用重点**：字段区分大小写；使用 Kotlin 属性名而非 JSON 名；ACC 为 0–1；时间默认 UTC；普通可空字段先判断
null；仅允许字段表中的直接属性及已注册的 Mod 属性。不能访问 `s.user.xxx`、`s.beatmap.xxx`、`s.statistics.xxx` 或
`u.statistics.xxx`。

## 2. 常用表达式速查

每行都是独立的布尔规则，可直接组合使用。以下阈值仅为示例。

| 需求                         | 表达式                                                                               |
|------------------------------|--------------------------------------------------------------------------------------|
| 已通过                       | `s.passed`                                                                           |
| 300 PP 以上                  | `s.pp >= 300.0`                                                                      |
| 98% ACC                      | `s.acc >= 0.98`                                                                      |
| FC                           | `s.fullCombo`                                                                        |
| S 及以上                     | `s.rank >= 'S'`                                                                      |
| 无 miss 和 50, 至多 3 个 100 | `s.miss == 0 && s.50 == 0 && s.100 <= 3`                                             |
| 滑条尾全部命中               | `s.sliderTailHit == s.maxSliderTailHit`                                              |
| osu! 模式                    | `s.mode == 'OSU'`                                                                    |
| Lazer 成绩                   | `s.isLazer`                                                                          |
| 5–6 星                       | `m.star >= 5.0 && m.star < 6.0`                                                      |
| BPM 大于 180                 | `m.bpm > 180.0`                                                                      |
| AR 至少 9                    | `m.ar != null && m.ar >= 9.0`                                                        |
| 谱面名称包含 Expert          | `m.difficultyName.contains('Expert')`                                                |
| 指定玩家                     | `u.userID == 12345`                                                                  |
| 指定用户名                   | `u.name == 'demo'`                                                                   |
| 中国玩家                     | `u.countryCode == 'CN'`                                                              |
| 包含 HD                      | `s.mods.exists(mod, mod.acronym == 'HD')`                                            |
| 同时包含 HD 和 HR            | `s.mods.exists(mod, mod.acronym == 'HD') && s.mods.exists(mod, mod.acronym == 'HR')` |
| 不含 DT 或 NC                | `!s.mods.exists(mod, mod.acronym in ['DT', 'NC'])`                                   |
| 无 Mod 元素                  | `size(s.mods) == 0`                                                                  |
| 存在减速 Mod                 | `s.mods.exists(mod, mod.speedChange < 1.0)`                                          |
| 最近 30 天                   | `s.time >= days(-30) && s.time <= days(0)`                                           |
| 最近半年                     | `s.time >= months(-6) && s.time <= days(0)`                                          |
| 有 bestID                    | `has(s.bestID)`                                                                      |

按星级设置不同 ACC 门槛：

```cel
s.passed && s.acc >= (if m.star >= 6.0 { 0.96 } else { 0.98 })
```

## 3. 运算与类型

```cel
s.score > 10000 && s.acc > 0.95 && u.userID < 5000 && m.star > 5
```

| 用途       | 语法                             |
|------------|----------------------------------|
| 且, 或, 非 | `a && b`, `a                     || b`, `!a` |
| 相等, 不等 | `a == b`, `a != b`               |
| 大小比较   | `>`, `>=`, `<`, `<=`             |
| 算术       | `+`, `-`, `*`, `/`, `%`          |
| 条件选择   | `condition ? a : b`, 或下文的 if |
| 集合成员   | `value in list`                  |
| 索引       | `list[index]`, `map[key]`        |

布尔值写成 `true` 和 `false`, 空值写成 `null`, 字符串可用单引号或双引号. `&&` 优先于 `||`, 复杂组合建议明确加括号.

`s.rank` 和 `s.lazerRank` 直接参与 `>`, `>=`, `<`, `<=` 时按 `F < D < C < B < A < S < SH < X < XH` 比较.
例如 `s.rank >= 'S'` 和 `'S' <= s.rank` 都匹配 `S`, `SH`, `X`, `XH`. 大小比较忽略等级大小写, `SS` 等同于 `X`,
`SSH` 等同于 `XH`, 无效等级字面量会在编译时被拒绝. `==`, `!=` 和 `in` 仍按原字符串匹配.

已启用整数和浮点数之间的大小比较, 因而 `m.star < 6` 可用. 算术和相等判断不要依赖隐式转换, double 属性使用浮点字面量:

```cel
m.bpm == 180.0 && double(s.score) / 1000000.0 >= 0.9
```

`5 / 2` 返回整数 `2`, 浮点除法写成 `5.0 / 2.0`. 支持 `int(...)`, `double(...)`, `string(...)` 标准转换. 不支持用 `^`
表示乘方, 未注册额外的 `math.*` 扩展.

直接可空字段可以显式判断, 例如 `s.bestID != null && s.bestID > 0`. `has(s.bestID)` 表示该公开属性的当前值非 null, `0`,
`false` 和空字符串仍算存在. 普通根字段一般不自动添加 null 保护; 时间字段参与大小比较时的保护规则见时间运算章节.

## 4. Kotlin 风格 if 返回值

```cel
if m.star >= 6 {
    s.acc >= 0.96
} else if m.star >= 5 {
    s.acc >= 0.98
} else {
    s.acc >= 0.99
}
```

分支可以返回数字等中间值, 再参与后续运算:

```cel
s.acc >= (if m.star >= 6 { 0.96 } else { 0.98 })
```

条件可以带括号, 也支持嵌套 if:

```cel
if (s.passed) {
    if u.userID < 5000 { m.star >= 5 } else { m.star >= 6 }
} else {
    false
}
```

if 在预编译前转换为 CEL 三元表达式, 仅执行选中的分支. 每个 if 必须带 `else`, 每个分支只包含一个表达式, 不支持变量声明,
赋值, 多语句块或 `return`. 分支类型仍由 CEL 检查, 整条规则最终仍须为 Boolean.

这是 if 表达式兼容, 不是完整 Kotlin 语法; 不支持 Kotlin 的 `?.` 或 `?:`.

## 5. 集合与字符串

列表从 `0` 开始, 索引前先检查长度. `has(s.mods[0].speedChange)` 不能代替长度检查:

```cel
size(s.mods) > 0 && s.mods[0].speedChange < 1.0
```

常用集合组合:

```cel
s.mods.exists(mod, mod.acronym == 'HD')
```

```cel
s.mods.all(mod, mod.acronym in ['HD', 'HR', 'DT', 'NC'])
```

```cel
s.mods.exists_one(mod, mod.acronym in ['DT', 'NC'])
```

```cel
size(s.mods.filter(mod, mod.speedChange < 1.0)) >= 1
```

```cel
'HD' in s.mods.map(mod, mod.acronym)
```

`mod` 是宏内部的局部变量名, 可以更换. 空列表的 `all` 返回 true, `exists` 和 `exists_one` 返回 false. Set 适配为列表,
不要依赖其索引顺序.

Map 用 `key in map` 判断键是否存在, 用 `map[key]` 读取值. 例如 `{'HD': true}['HD'] == true`. 不存在的键可能导致执行错误,
null 键不被接受.

字符串操作:

```cel
m.difficultyName.contains('Expert') && !u.name.startsWith('test')
```

```cel
u.name.endsWith('_bot') || size(u.name) >= 3
```

```cel
u.name.matches('^[A-Za-z0-9_]+$')
```

`matches` 使用 RE2 语法, 需要完整匹配时显式加首尾锚点. 字符串使用 `+` 拼接, 数字先 `string(...)` 转换.

枚举按 `name` 适配为字符串, 例如 `s.mode == 'OSU'`, 不要写 `s.mode.name` 或 `OsuMode.OSU`.

## 6. 日历时间与 Unix 秒时间戳

| 调用                                | 返回值                               |
|-------------------------------------|--------------------------------------|
| `years(n)`                          | 当前 UTC 时间偏移 n 年后的时间对象   |
| `months(n)`                         | 当前 UTC 时间偏移 n 个月后的时间对象 |
| `days(n)`                           | 当前 UTC 时间偏移 n 天后的时间对象   |
| `timestamp()`                       | 当前 Unix 秒数, 类型为 int           |
| `timestamp(time)`                   | 时间对象对应的 Unix 秒数             |
| `timestamp('2026-01-01T00:00:00Z')` | ISO 时间字符串对应的 Unix 秒数       |
| `timestamp(123)`                    | 原样返回整数秒数 123                 |

日历函数接受一个有符号整数, 负数向过去偏移, 正数向未来偏移, 0 表示当前时间. 不接受小数, 字符串或布尔参数. 函数返回时间点,
不是时长. `now()` 和 `duration(...)` 已移除, 不再接受 `duration('6M')` 等写法.

按 UTC 日历计算, 不使用服务器本地时区, 自动处理月末和闰年:

| 当前时间               | 调用         | 结果                   |
|------------------------|--------------|------------------------|
| `2024-03-31T12:00:00Z` | `months(-1)` | `2024-02-29T12:00:00Z` |
| `2024-02-29T12:00:00Z` | `years(1)`   | `2025-02-28T12:00:00Z` |
| `2024-03-01T12:00:00Z` | `days(-1)`   | `2024-02-29T12:00:00Z` |

同一次 `evaluate` 只读取一次时钟, 所有日历函数和 `timestamp()` 共用该快照. 因此 `years(0) == months(0)` 和
`timestamp() == timestamp(days(0))` 成立. 复用或恢复 Program 时每次执行重新读取时间, 不固定在编译或保存时间.

筛选最近 6 个月内结束的成绩, 排除未来时间:

```cel
s.time >= months(-6) && s.time <= days(0)
```

筛选最近 1 年或最近 30 天:

```cel
s.time >= years(-1) && s.time <= days(0)
```

```cel
s.time >= days(-30) && s.time <= days(0)
```

以下两种写法等价:

```cel
s.time > months(-6)
s.time > timestamp() - months(-6)
```

`timestamp() - years(n)`, `timestamp() - months(n)`, `timestamp() - days(n)` 在类型检查前分别转换为右侧日历函数.
这里的减号只是兼容语法, 不是数学减法, 方向始终由 n 的正负决定. 仅上述形式具有此语义, 不应推广到任意整数或时间对象的减法.

普通 Unix 秒运算仍然保留, 例如最近 30 天:

```cel
timestamp() - timestamp(s.time) >= 0 &&
timestamp() - timestamp(s.time) <= 2592000
```

固定时间范围:

```cel
timestamp(s.time) >= timestamp('2026-01-01T00:00:00Z') &&
timestamp(s.time) < timestamp('2027-01-01T00:00:00Z')
```

时间对象与整数秒数是不同类型, 不要直接写 `s.time > timestamp()` 或 `s.time > timestamp('...')`. `timestamp(...)` 返回秒数,
不是 CEL 内建同名函数的时间对象构造语义. 秒数不保留亚秒精度, ISO 字符串需要包含时区.

### 缺失时间的大小比较

时间字段参与 `>`, `>=`, `<`, `<=` 布尔比较时自动增加存在性保护. 缺失时间返回 false, 不再因 `null >= timestamp`
报重载错误:

```cel
s.startedTime >= s.startedTime
s.startedTime > months(-6)
```

当 `s.startedTime` 为 null 时, 上述两条均为 false; 缺失时间的比较取反也为 false. 这不代表所有涉及 null 的运算都安全,
单独提取 `timestamp(s.startedTime)` 等场景仍应先检查存在性. `has` 和显式 null 判断保留原义:

```cel
!has(s.startedTime) && s.startedTime == null
```

可用 if 选择缺失时间的替代值, 仅保护实际选中的分支:

```cel
(if has(s.startedTime) { s.startedTime } else { s.time }) >= days(-30)
```

## 7. 空值、Mod 特殊规则与错误处理

### Mod 字段保护

编译时合并 LazerMod 及所有 sealed 子类型的直接公开属性:

- 同名属性适配后的 CEL 类型一致时保留静态类型, 例如 `speedChange` 为 double.
- 同名属性的 CEL 类型冲突时降为 `dyn`, 具体运算可能在执行时发生类型错误.
- `settings` 等嵌套对象不开放, 但公开代理 getter 如 `speedChange`, `adjustPitch`, `retries` 可直接使用.

例如在包含 HD 和 HT 的列表中筛选变速模组:

```cel
s.mods.exists(mod, mod.speedChange < 1.0)
```

引擎在布尔判断位置自动增加存在性保护, 效果相当于:

```cel
s.mods.exists(mod, has(mod.speedChange) && mod.speedChange < 1.0)
```

HD 没有 speedChange, 对该元素的判断为 false; HT 有该 getter 且值非 null 时才进行比较. null 也按不存在处理.

保护放在各个判断分支上, 不会让一个缺字段破坏其他 `||` 分支:

```cel
s.mods.exists(mod, mod.speedChange < 1.0 || mod.acronym == 'HD')
```

算术判断也先检查涉及的字段:

```cel
s.mods.exists(mod, mod.speedChange + 0.25 == 1.0)
```

缺字段的否定判断同样返回 false. 例如 HD 上的 `!(mod.speedChange < 1.0)` 不会因缺字段而变成 true. 显式的
`!has(mod.speedChange)` 则保留原义, 用于筛选缺字段的元素.

注意边界:

- 未在任何子类型中声明的字段仍在编译时报错, 不是任意字段都返回 false.
- 自动保护针对布尔判断, 不会为 `map(mod, mod.speedChange)` 这样的数值提取填默认值. 先 `filter` 或显式用 `has` 和 if 兜底.
- `!s.mods.exists(...)` 是否定整个集合结果, 不等于对单个字段判断取反, 仍遵循正常集合逻辑.
- 不吞掉 getter 自身的异常, 索引越界, 除零或实际类型不匹配错误.

### 错误处理

以下情况在编译阶段拒绝:

```cel
s.statistics.great > 0
s.mods[0].settings.speedChange < 1.0
s.mods[0].unknown > 0
m.bpm + true > 0
s.score + 1
```

最后一条是合法算术, 但结果不是 Boolean. CEL 解析或类型错误抛出 `CelValidationException`; if 结构不完整,
预处理时发现的括号或字符串结构错误, 简写配置错误抛出 `IllegalArgumentException`.

执行时仍可能出现 getter 异常, 除零, 整数溢出, 索引越界, Map 键缺失, 普通可空字段运算或 dyn 类型不匹配. 除明确约定的 mod
缺字段判断及时间字段大小比较保护外, 不要把执行错误等同于返回 false, 调用方应自行决定记录错误或终止处理.

## 8. 完整根字段列表

以下为提供的全部根字段快照。`?` 表示可空；`google.protobuf.Timestamp` 是时间对象，不是 Unix 秒。别名与目标字段等价。

### 8.1 s - 成绩

| 字段                  | 类型                                      | 别名目标       |
|-----------------------|-------------------------------------------|----------------|
| `s.acc`               | `double`                                  | `s.accuracy`   |
| `s.accuracy`          | `double`                                  | —              |
| `s.approximateRank`   | `string?`                                 | —              |
| `s.beatmapID`         | `int`                                     | —              |
| `s.bestID`            | `int?`                                    | —              |
| `s.buildID`           | `int?`                                    | —              |
| `s.classicScore`      | `int`                                     | —              |
| `s.endedTime`         | `google.protobuf.Timestamp`               | —              |
| `s.endedTimeString`   | `string`                                  | —              |
| `s.fullCombo`         | `bool`                                    | —              |
| `s.hasReplay`         | `bool`                                    | —              |
| `s.isLazer`           | `bool`                                    | —              |
| `s.lazerAccuracy`     | `double`                                  | —              |
| `s.lazerRank`         | `string`                                  | —              |
| `s.legacyScore`       | `int?`                                    | —              |
| `s.legacyScoreID`     | `int`                                     | —              |
| `s.maxCombo`          | `int`                                     | —              |
| `s.mode`              | `string`                                  | —              |
| `s.mods`              | `list<com.now.nowbot.model.osu.LazerMod>` | —              |
| `s.passed`            | `bool`                                    | —              |
| `s.perfectCombo`      | `bool`                                    | —              |
| `s.pp`                | `double`                                  | —              |
| `s.ppDouble`          | `double?`                                 | —              |
| `s.preserve`          | `bool`                                    | —              |
| `s.previewName`       | `string`                                  | —              |
| `s.processed`         | `bool`                                    | —              |
| `s.rank`              | `string`                                  | —              |
| `s.ranked`            | `bool`                                    | —              |
| `s.ranking`           | `int?`                                    | —              |
| `s.rawScore`          | `int`                                     | —              |
| `s.replay`            | `bool`                                    | —              |
| `s.ruleset`           | `int`                                     | —              |
| `s.score`             | `int`                                     | —              |
| `s.scoreHit`          | `int`                                     | —              |
| `s.scoreID`           | `int`                                     | —              |
| `s.startedTime`       | `google.protobuf.Timestamp?`              | —              |
| `s.startedTimeString` | `string`                                  | —              |
| `s.time`              | `google.protobuf.Timestamp`               | `s.endedTime`  |
| `s.totalCombo`        | `int`                                     | —              |
| `s.totalHit`          | `int`                                     | —              |
| `s.combo`             | `int`                                     | `s.totalCombo` |
| `s.tth`               | `int`                                     | `s.totalHit`   |
| `s.type`              | `string`                                  | —              |
| `s.userID`            | `int`                                     | —              |

#### 命中统计

以下字段均为 `int`, 直接从 `s` 读取. 每个原始 lazer 字段都有对应的 `max` 前缀字段, 例如 `s.largeTickHit` 读取实际值,
`s.maxLargeTickHit` 读取 `maximumStatistics` 中的值.

| 原始统计         | 字段                                                                     |
|------------------|--------------------------------------------------------------------------|
| 基础判定         | `s.perfect`, `s.great`, `s.good`, `s.ok`, `s.meh`, `s.miss`              |
| Tick             | `s.largeTickHit`, `s.largeTickMiss`, `s.smallTickHit`, `s.smallTickMiss` |
| 滑条尾和忽略判定 | `s.sliderTailHit`, `s.ignoreHit`, `s.ignoreMiss`                         |
| 奖励和连击       | `s.largeBonus`, `s.smallBonus`, `s.legacyComboIncrease`                  |

| 判定 | 字段         | 默认别名      | 数字简写 | 对应统计                                   |
|------|--------------|---------------|----------|--------------------------------------------|
| Miss | `s.miss`     | `s.countMiss` | -        | `miss`                                     |
| 50   | `s.count50`  | `s.n50`       | `s.50`   | `meh`, Catch 取 `smallTickHit`, Taiko 为 0 |
| 100  | `s.count100` | `s.n100`      | `s.100`  | `ok`, Catch 取 `largeTickHit`              |
| 200  | `s.count200` | `s.n200`      | `s.200`  | `good`                                     |
| 300  | `s.count300` | `s.n300`      | `s.300`  | `great`                                    |
| 320  | `s.count320` | `s.n320`      | `s.320`  | `perfect`                                  |

数字简写在解析前转换为对应的 `count` 字段, 不属于可删除的别名. `s.statistics` 和 `s.maximumStatistics` 本身不开放.

### 8.2 m — 谱面（41 项）

| 字段                 | 类型                         | 别名目标       |
|----------------------|------------------------------|----------------|
| `m.ar`               | `double?`                    | —              |
| `m.beatmapID`        | `int`                        | —              |
| `m.beatmapsetID`     | `int`                        | —              |
| `m.bpm`              | `double`                     | —              |
| `m.circles`          | `int?`                       | —              |
| `m.convert`          | `bool?`                      | —              |
| `m.cs`               | `double?`                    | —              |
| `m.currentPlayCount` | `int?`                       | —              |
| `m.deletedAt`        | `google.protobuf.Timestamp?` | —              |
| `m.difficultyName`   | `string`                     | —              |
| `m.fail`             | `int`                        | —              |
| `m.fails`            | `list<int>`                  | —              |
| `m.hasLeaderBoard`   | `bool`                       | —              |
| `m.hitLength`        | `int?`                       | —              |
| `m.hp`               | `double?`                    | —              |
| `m.lastUpdated`      | `string?`                    | —              |
| `m.lazerOnly`        | `bool`                       | —              |
| `m.mapperID`         | `int`                        | —              |
| `m.mapperIDs`        | `list<int>`                  | —              |
| `m.maxCombo`         | `int?`                       | —              |
| `m.md5`              | `string?`                    | —              |
| `m.mode`             | `string`                     | —              |
| `m.modeInt`          | `int?`                       | —              |
| `m.modeStr`          | `string`                     | —              |
| `m.od`               | `double?`                    | —              |
| `m.originalStar`     | `double`                     | —              |
| `m.passCount`        | `int?`                       | —              |
| `m.playCount`        | `int`                        | —              |
| `m.previewName`      | `string`                     | —              |
| `m.ranked`           | `int`                        | —              |
| `m.retries`          | `list<int>`                  | —              |
| `m.retry`            | `int`                        | —              |
| `m.scoreAble`        | `bool?`                      | —              |
| `m.sliders`          | `int?`                       | —              |
| `m.spinners`         | `int?`                       | —              |
| `m.star`             | `double`                     | `m.starRating` |
| `m.starRating`       | `double`                     | —              |
| `m.status`           | `string`                     | —              |
| `m.totalLength`      | `int`                        | —              |
| `m.totalNotes`       | `int`                        | —              |
| `m.url`              | `string?`                    | —              |

### 8.3 u — 玩家（17 项）

| 字段                | 类型      | 别名目标     |
|---------------------|-----------|--------------|
| `u.avatarUrl`       | `string?` | —            |
| `u.countryCode`     | `string`  | —            |
| `u.coverUrl`        | `string?` | —            |
| `u.defaultGroup`    | `string?` | —            |
| `u.isActive`        | `bool`    | —            |
| `u.isBot`           | `bool`    | —            |
| `u.isDeleted`       | `bool`    | —            |
| `u.isMutual`        | `bool`    | —            |
| `u.isOnline`        | `bool`    | —            |
| `u.isSupporter`     | `bool`    | —            |
| `u.lastVisitString` | `string?` | —            |
| `u.name`            | `string`  | `u.username` |
| `u.pmFriendsOnly`   | `bool?`   | —            |
| `u.profileColor`    | `string?` | —            |
| `u.supportLevel`    | `int?`    | —            |
| `u.userID`          | `int`     | —            |
| `u.username`        | `string`  | —            |

### 8.4 Mod 属性

原文确认的直接属性包括 `acronym`、`speedChange`（double）、`adjustPitch`、`retries`。后两项的类型及完整子类适用范围未提供，不应猜测。通过
`engine.fields()` 获取完整动态字段列表。`s.mods[].speedChange` 是描述路径，不是表达式语法。

### 8.5 默认别名与字段边界

| 简写     | 实际属性                    |
|----------|-----------------------------|
| `s.acc`  | `s.accuracy`                |
| `s.time` | `s.endedTime`, 成绩结束时间 |
| `m.star` | `m.starRating`              |
| `u.name` | `u.username`                |

`s.acc` 使用 Model 的 stable accuracy getter, 范围为 `0.0` 到 `1.0`; `s.lazerAccuracy` 是另一个直接属性. `s.time`
当前指向结束时间, 不是 `s.startedTime`; 需要开始时间时应显式使用 `s.startedTime`, 该字段可能为 null.

| 变量 | 数据来源                      | 可用示例                                                |
|------|-------------------------------|---------------------------------------------------------|
| `s`  | evaluate 传入的 `LazerScore`  | `s.score`, `s.accuracy`, `s.pp`, `s.passed`, `s.mods`   |
| `u`  | `s.user`, 类型为 `MicroUser`  | `u.username`, `u.userID`, `u.isActive`, `u.isSupporter` |
| `m`  | `s.beatmap`, 类型为 `Beatmap` | `m.starRating`, `m.bpm`, `m.difficultyName`             |

自动发现直接公开 Kotlin 属性, 包括继承属性和计算属性的 getter, 不需要逐项配置. 使用 Kotlin 属性名, 区分大小写, 不使用
JSON 注解中的字段名.

只开放支持类型的直接字段, 不递归注册对象图, 不开放普通成员方法或私有字段. 例如:

```cel
u.name == 'demo' && m.starRating > 5
```

以下访问不再开放, 即使先使用 `has` 判断也不能绕过编译检查:

```cel
s.statistics.great > 0
s.beatmap.starRating > 5
u.statistics.pp < 5000
```

`MicroUser` 没有直接的 `pp`, `accuracy`, `totalHits` 属性, 因此 `u.pp`, `u.acc`, `u.tth` 均不可用, `u.statistics.pp`
也不开放. 需要额外业务数据时, 应由 Model 提供直接代理 getter. `u` 和 `m` 只是内部对象的根变量别名, 不会开放 `s.user.xxx`
或 `s.beatmap.xxx` 嵌套访问.

唯一的对象访问例外是 LazerMod: 允许 `s.mods` 中的 mod 元素访问自己的直接属性, 不允许继续访问 `mod.settings.xxx` 或其他嵌套对象.

支持的直接属性类型:

| Kotlin / Java 类型                                   | CEL 表示                        |
|------------------------------------------------------|---------------------------------|
| `Boolean`                                            | `bool`                          |
| `Byte`, `Short`, `Int`, `Long`, `BigInteger`         | `int`, 有符号 64 位整数         |
| `Float`, `Double`, `BigDecimal`                      | `double`                        |
| `String`, `Char`, `UUID`, enum                       | `string`                        |
| `ByteArray`                                          | `bytes`                         |
| `Instant`, `OffsetDateTime`, `ZonedDateTime`, `Date` | 时间对象 `timestamp`            |
| `java.time.Duration`                                 | `duration`                      |
| 标量数组和 `Iterable<标量>`                          | `list`                          |
| 标量 Map                                             | `map`, 键限 string / int / bool |
| `LazerMod` 或其集合元素                              | 只开放 mod 的直接属性           |

其他对象, `Any`, 无法确定元素类型的集合, 嵌套集合和包含普通 Model 的集合不开放. `BigInteger` 超出 64 位范围会报错,
`BigDecimal` 转 double 可能损失精度.

## 9. AI 表达式生成规范

可将本节与第 8 节字段表一起作为 AI 上下文。生成规则时：

1. 默认只输出一条 CEL 布尔表达式，不输出 Kotlin 代码、赋值或 `return`。
2. 仅使用字段表中的完整字段名或明确注册的别名。不存在的字段应说明无法表达，不得编造。
3. 百分比 ACC 转换为 0–1；double 字面量使用小数形式；混合算术显式转换。
4. 普通可空字段先用 `has(field)` 或 `field != null` 保护；索引先检查长度。
5. Mod 使用集合宏，禁止访问 `settings`；不要猜测未列出的 Mod 属性类型。
6. 相对时间优先使用 `days(-n)`、`months(-n)`、`years(-n)`，最近范围加当前时间上界。固定日期使用 `timestamp(s.time)` 与
   `timestamp('ISO-8601')` 比较。
7. 禁止 `now()`、`duration(...)`、`?.`、`?:`、`math.*`、`^` 乘方以及未注册的函数。
8. Kotlin 风格 if 必须包含 else，每个分支仅一个表达式；最终结果为 bool。
9. 不确定枚举值、业务字段含义或 Mod 类型时先请求确认，不将猜测当作事实。
10. 生成后由 `engine.compile()` 验证；不能将编译成功等同于执行一定成功。

## 10. Kotlin 开发接口

### 字段查询与别名管理

```kotlin
val engine = ScoreExpressionEngine
val fields: List<ScoreModelAdapter.Field> = engine.fields()
val aliases: Map<String, String> = engine.aliases()
```

`Field` 返回:

| 字段          | 含义                                                      |
|---------------|-----------------------------------------------------------|
| `name`        | 完整名称, 例如 `s.score`, `s.acc`, `s.mods[].speedChange` |
| `type`        | CEL 类型, 例如 `int`, `double`, `list<string>`            |
| `nullable`    | 声明是否可空, 不代表所有 mod 子类都拥有该字段             |
| `aliasOf`     | 简写指向的直接字段, 普通字段为 null                       |
| `availableOn` | mod 字段适用的子类型全名集合, 普通字段为空集合            |

`s.mods[].speedChange` 是查询结果的描述路径, 不是可以直接执行的 CEL 表达式. 实际访问使用集合宏或有效索引.
返回列表不会递归展开普通对象.

新增及删除简写:

```kotlin
engine.addAlias("s.points", "s.score")
val program = engine.compile("s.points > 10000")

val aliases = engine.aliases() // "s.points" -> "s.score"
val removed: Boolean = engine.removeAlias("s.points")
```

规则:

- 简写及目标使用 `s.xxx`, `u.xxx` 或 `m.xxx`, 且必须属于同一个根变量.
- 目标必须是已开放的真实直接字段, 不能指向另一个简写或嵌套路径.
- 不允许遮蔽真实字段, 重复简写或使用关键字. 每个目标字段最多一个简写, 更换前先删除旧简写.
- 配置存储在公开的 `ScoreModelAdapter.alias` 内存映射中, 进程内共享, 暂不持久化.
- 底层映射格式为 `KClass -> (真实属性名 -> 简写名)`, 例如 `LazerScore::class -> ("accuracy" -> "acc")`.
- 推荐通过接口修改. 手动修改底层映射也必须符合规则, 不要无同步地并发修改其内部 Map.
- 字段查询, 简写查询和新编译读取当前映射. 已编译 Program 保留自己的字段快照, 删除简写不影响它继续执行.

### 编译、执行与持久化

```kotlin
val engine = ScoreExpressionEngine
val program = engine.compile(
    "s.passed && s.acc >= 0.98 && u.userID < 5000 && m.star >= 5"
)

val matched: Boolean = program.evaluate(score)
val nextMatched: Boolean = program.evaluate(nextScore)
```

引擎是 Kotlin object, 不使用构造函数. `evaluate` 只接收 `LazerScore`, 每次从该成绩读取 `user` 和 `beatmap`, 不再单独传入用户和谱面.

预编译执行 if 转换, 日历兼容语法转换, 静态检查, mod 和时间字段保护及执行计划构建. 同一规则复用 Program, 不要每筛选一条数据就重新编译.

属性 getter 按需读取. 不会递归抓取整个对象图, 但 getter 内部仍可有业务计算或异常. 一次执行期间不要并发修改传入实例.

模块内部测试可通过 internal 重载注入时钟, 公共接口默认使用系统 UTC 时钟:

```kotlin
val clock = Clock.fixed(Instant.parse("2026-12-08T06:00:00Z"), ZoneOffset.UTC)
val program = engine.compile("s.time >= months(-6)", clock)
val restored = engine.restore(engine.compileToBytes("s.time >= months(-6)"), clock)
```

### 编译结果持久化

```kotlin
val bytes: ByteArray = engine.compileToBytes(
    "if s.passed { s.mods.exists(mod, mod.speedChange < 1.0) } else { false }"
)
// bytes 可由调用方保存到文件或数据库.
val restored = ScoreExpressionEngine.restore(bytes)
val matched: Boolean = restored.evaluate(score)
```

`compileToBytes` 保存经过 if / 日历兼容转换, 静态检查及 mod / 时间字段保护的最终 CheckedExpr protobuf, 不是原始文本或
Model 实例. `restore` 读取 AST 并重建执行计划, 校验最终类型为 Boolean. 恢复后的日历函数及 `timestamp()` 仍在每次执行时取当前时钟,
不会固定为保存时间.

字节不包含简写配置, 恢复时需要保留对应简写映射及兼容的 Model / CEL 版本. `restore` 不重新编译规则文本, 只用于可信的编译产物;
损坏字节或非 Boolean AST 会被拒绝.

字节缓存命中后仍需 `restore` 构建执行计划. 同一进程中频繁执行相同规则时, 优先缓存 Program; 字节缓存更适合持久化或跨进程恢复.
引擎不内置业务缓存, 由调用方保存和管理.

本次接口和时间语义变更后, 必须使旧字节缓存失效并重新编译原始规则. `restore` 不重新运行文本转换和保护重写, 不能用它自动迁移旧规则.
尤其是 `u` 从 OsuUser 改为 MicroUser, `s.time` 当前指向 endedTime, 以及旧 now/duration 规则都需要检查.

### 基准测试

[ScoreTest 的 main1](<src/test/java/com/now/nowbot/util/ScoreTest.kt>) 包含回归检查和基准测试, 不应与读取本地 JSON 的
main 入口混淆. 基准先预热 30 次, 再随机生成 500 条表达式, 每条含 9-15 个条件, 分别统计以下阶段的平均, 最小, 最大耗时,
单位为 us:

- 表达式字符串生成.
- compile.
- 直接 evaluate.
- compileToBytes 加缓存写入.
- 缓存读取加 restore.
- 恢复后 evaluate.

每条表达式同时检查直接执行和缓存恢复后的结果一致. 这是 JVM 内的粗略基准, 固定执行顺序, JIT 和 GC 都会影响结果,
不能将单次极值当作稳定性能保证.

实现入口: [ScoreExpressionEngine](<src/main/java/com/now/nowbot/util/score/ScoreExpressionEngine.kt>),
字段适配: [ScoreModelAdapter](<src/main/java/com/now/nowbot/util/score/ScoreModelAdapter.kt>),
启动示例: [ScoreTest](<src/test/java/com/now/nowbot/util/ScoreTest.kt>).
