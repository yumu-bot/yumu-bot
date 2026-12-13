<p style="text-align: center">
 <img src=".github/assets/logo.png" width="580" height="340" alt="YUMU">
</p>

<div style="text-align: center">

## Yumubot

*连接 osu! 并处理数据的 bot 后端*

</div>

<p style="text-align: center">
    <a href="https://docs.365246692.xyz">使用文档</a>
    ·
    <a href="#运行">部署文档</a>
    ·
    <a href="#相关项目">相关项目</a>
</p>

<div style="text-align: center">

[![YUMU](https://repobeats.axiom.co/api/embed/2e023b139aefd7ca09d5d1ba6fbd80d54f2d05da.svg "Repobeats analytics image")](https://github.com/yumu-bot/yumu-bot)

</div>

## 运行

### 下载 jar 包

访问 [release](https://github.com/yumu-bot/yumu-bot/releases) 下载最新版本的 jar 包

### 运行环境

#### 必备

- Java Runtime Environment (JRE，JDK 包含它)
  - 没它你没办法运行 jar
  - 最低 [22](https://www.oracle.com/java/technologies/downloads/)，或者支持虚拟线程、[FFM API](https://inside.java/2025/06/14/javaone-ffm/) 的更高正式版本
  - 代码目标 Kotlin 版本是 2.3+
  - 在 260228 (v0.7.6) 之前的提交，使用的目标 Kotlin 是 2.0
  - 在 260723 (v0.8.3) 之前的提交，使用的 JRE 是 21 Preview
  - 如果你想测试并运行一个较早版本的实例（比如 legacy 分支），可能需要 JRE 17（没有目标 Kotlin）
- PostgreSQL 数据库
  - 记录存储各种信息，避免鸿儒 ppy 的 api
  - 最低 15，越新越好
  - 这个数据库根本不重，实际上能运行在很低配置的机器（大于等于 Raspberry Pi 4B 或 5）上。
  - 你也可以考虑只运行一个客户端，存储的数据库跑在其他机器上。
  - 主程序更重（并且至少需要 512MB 内存）

#### 可选

简称你必然会踩到的坑

- pom
  - com.mikuac.shiro 2.5.3
    - 项目里有一个只有服务器上才有的的 2.5.3-beta 包
    - 如果您需要在 IDE 里测试运行，请将它改成 2.5.3
    - 未来修改
  - com.yumu.yumu-lib 0.0.4
    - 访问 [release](https://github.com/yumu-bot/yumu-bot/releases/download/v0.8.3/yumu-client-0.0.4.jar) 直接下载
    - 运行 mvn install:install-file -Dfile=这个 JAR 在本地磁盘上的位置 -DgroupId=com.yumu -DartifactId=yumu-lib -Dversion=0.0.4 -Dpackaging=jar
    - 这个依赖只负责官方 qq 机器人部分的代码。
    - 您也可以尝试直接移除这个依赖以及依赖相关的代码（双击 shift，并搜索 com.yumu 相关的代码类，直接删除即可）
  - me.aloic.rosu-pp-java 0.0.1
    - [原项目地址](https://github.com/MaxOhn/rosu-pp)
    - 访问[这个分支编译](https://github.com/YumeMuzi/rosu-pp-java-arm-support/actions/runs/34044314202/artifacts/9992671800)来解压，并安装 rosu-pp-java-0.0.1.jar
    - 运行 mvn install:install-file -Dfile=这个 JAR 在本地磁盘上的位置 -DgroupId=me.aloic -DartifactId=rosu-pp-java -Dversion=0.0.1 -Dpackaging=jar
    - 暂时只支持 linux-x86-64、windows-x86-64、macos-arm64、linux-arm64。
    - ios、macos-x86-64 不行。
- [Yumu 绘图模块](https://github.com/yumu-bot/yumu-image) 
  - 用于将获取的数据绘制成可视化图片
  - 如果不运行，则只有一小部分功能，会以最基本的形式返回文字信息
  - 注意保证 8388 端口可用（你可以自行修改，记得同步修改绘图那边的端口）
- ~~Redis 数据库~~
  - 草你妈，redis 被我干掉了
  - 你可以不用了
  - ~~如果你是开发者（想在 IDE 里运行这个项目）~~
    - ~~如果你没（或没法）装 Redis，请注释掉所有 @Cacheable（因为 application.yaml 配置项没有用）~~
    - ~~将 IdempotentService 基本都注释掉，改成简单的 Caffeine 实现~~
  - ~~如果你是用户（想使用 .jar 运行代码）~~
    - ~~查看[Redis 连接问题解决](#redis-连接问题解决)~~
- rosu-pp 本地计算
- cosu 本地计算
  - 访问[项目 OsuApiWrap](https://github.com/yumu-bot/OsuApiWrap)
  - 注意保证 23316 端口可用（你可以自行修改）
  - 在项目文件夹下，直接 ```dotnet run --project OsuApi.csproj```
  - 或者使用 just：
    - Windows (PowerShell/Chocolatey): choco install just 或 winget install casey.just 
    - Mac (Homebrew): brew install just 
    - Linux: sudo apt install just 等
    - 在终端打开根目录，运行：```just --list```，尝试：```just run```
  - 如果你不想启用 cosu，可以去 application.yaml，将 cosu 移出 yumu.osu.priority
- pp-plus 表现分加算法
  - 注意保证 5000 端口可用（可以在 `yumu.pp-plus.url` 里自行修改地址和端口）
  - 可以使用 docker 运行。地址：```ghcr.io/syriiin/difficalcy-performanceplus:latest```
  - `yumu.pp-plus.version` 用来指定路由版本，可填 `auto` / `0` / `1` / `v0` / `v1`。该服务从 v1.0.0 起把接口从
    `/api/*` 挪到了 `/api/calculators/osu/*`，默认的 `auto` 会先请求新路由，404 时自动回退旧路由并缓存结果，
    所以新旧镜像都能直接跑
  - 如果你不想使用 pp+，直接禁用掉特定的功能即可。

### 配置文件

项目使用 spring boot 开发, 默认文件配置在 [application.yaml](src/main/resources/application.yaml), 根据注释进行修改.

可选: 在项目目录中创建 `logback.xml` 文件, 用于配置日志输出.

运行 `java -jar nowbot-linux.jar` 启动项目.

我们使用的启动参数：`java -Xmx5120m -Xms2048m -XX:+UseZGC -server -jar nowbot-linux.jar`

## 指定配置文件启动

项目支持通过命令行参数指定自定义配置文件路径，适用于不同环境（本地/服务器）切换：

```bash
# Linux / macOS
java -jar nowbot-linux.jar --spring.config.location=/opt/yumubot/application.yaml

# Windows (PowerShell)
java -jar nowbot-linux.jar --spring.config.location=C:\yumubot\application.yaml

# 使用默认配置文件（放在 jar 同目录下）
java -jar nowbot-linux.jar
```

> **提示**: 配置文件必须与 jar 包在同一目录，或使用绝对路径指定。推荐为不同环境创建独立的配置文件：
> - `application-windows.yaml` — Windows 本地开发
> - `application-server.yaml` — Linux 服务器部署

### 数据库配置

#### PostgreSQL 安装与初始化

##### Linux

```bash
# 1. 安装 PostgreSQL
sudo apt update
sudo apt install postgresql postgresql-contrib

# 2. 切换到 postgres 用户并进入 psql
sudo -i -u postgres
psql

# 3. 在 psql 中执行以下 SQL 完成全部授权
CREATE DATABASE bot;
CREATE USER yumu WITH PASSWORD '你的密码';
GRANT ALL PRIVILEGES ON DATABASE bot TO yumu;
\c bot
GRANT ALL ON SCHEMA public TO yumu;
GRANT ALL PRIVILEGES ON ALL TABLES IN SCHEMA public TO yumu;
GRANT ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public TO yumu;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON TABLES TO yumu;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON SEQUENCES TO yumu;
ALTER USER yumu WITH SUPERUSER;
\q
```

##### Windows

```powershell
# 1. 进入 PostgreSQL bin 目录（根据安装版本调整路径）
cd "C:\Program Files\PostgreSQL\15\bin"

# 2. 连接数据库（默认用 postgres 超级用户）
.\psql -U postgres

# 3. 执行与上面相同的 SQL 授权语句
```

#### application.yaml 中数据库相关配置

```yaml
spring:
  datasource:
    # PostgreSQL 连接地址（注意端口号，默认 5432，可能被改为 5433 等）
    url: jdbc:postgresql://127.0.0.1:5432/bot
    username: yumu          # 与上面 CREATE USER 创建的用户名一致
    password: 你的密码      # 与上面设置的密码一致
    driver-class-name: org.postgresql.Driver
    hikari:
      maximum-pool-size: 10    # 最大连接数
      minimum-idle: 1          # 最小空闲连接
```

> **常见错误排查**:
> - `FATAL: database "bot" does not exist` → 先执行 `CREATE DATABASE bot;`
> - `FATAL: password authentication failed` → 检查用户名和密码是否正确
> - `permission denied for schema public` → 执行 `GRANT ALL ON SCHEMA public TO 用户名;`
> - `must be owner of table xxx` → 执行 `ALTER USER 用户名 WITH SUPERUSER;`

### 配置文件详解

以下是 `application.yaml` 各配置项的详细说明：

#### 域名设置 (`yumu.*-domain`)

| 配置项 | 说明 | 示例 |
|--------|------|------|
| `private-domain` | 内网访问地址（不带端口） | `http://localhost` |
| `bind-domain` | 绑定域名，用于 OAuth 回调。**公网可访问**才能使用链接绑定和 friend 功能 | `http://dc1.zerowolf.top:20009` |
| `public-domain` | 公网域名。如果无法通过公网访问则保持与 private-domain 一致 | `http://dc1.zerowolf.top:20009` |

> **本地测试提示**: 如果没有公网域名/内网穿透，`bind-domain` 和 `public-domain` 可以填 `http://localhost:你的端口`，此时 OAuth 绑定不可用，但可以用 `!bind osu用户名` 直接按名字绑定。

#### 文件路径设置 (`yumu.file`)

| 配置项 | 说明 | Windows 示例 | Linux 示例 |
|--------|------|-------------|-----------|
| `root` | 基目录（所有其他路径基于此） | `C:/yumubot/` | `/opt/yumubot/` |
| `bgdir` | 图片素材目录 | `${yumu.file.root}img/` | |
| `font` | 字体文件目录 | `${yumu.file.root}font/` | |
| `imgbuffer` | 图片缓存目录 | `${yumu.file.root}imgbuffer/` | |
| `osuFilePath` | .osu 谱面文件缓存 | `${yumu.file.root}osufile/` | |
| `exportFile` | ExportFileV3 素材目录（来自 yumu-image releases） | `${yumu.file.bgdir}ExportFileV3/` | |

#### osu! API 设置 (`yumu.osu`)

| 配置项 | 说明 |
|--------|------|
| `id` | osu! OAuth 应用 ID（在 https://osu.ppy.sh/home/account/edit 注册获取） |
| `token` | osu! OAuth 应用 Token |
| `callbackPath` | OAuth 回调接口端点（默认 `/oauth`） |

#### HTTP 客户端设置 (`yumu.http`)

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `version` | 全局默认 HTTP 版本。`auto` 交给客户端协商；`http1.1` 强制 HTTP/1.1（关闭 h2c 升级并把 TLS ALPN 限制为 `http/1.1`）；`http2` 当前同步客户端不支持 | `auto` |

> ppy.sb 与 eliteronix（ETX 对决分）的 RestClient 固定使用 HTTP/1.1，不受 `version` 影响。

#### 服务端口 (`server.port`)

| 环境 | 推荐端口 |
|------|---------|
| 本地开发 | `20009` 或任意未被占用的端口 |
| 服务器部署 | `20009` 或根据需要调整 |

#### WebSocket 设置 (`shiro.ws`)

| 配置项 | 说明 | 默认值 |
|--------|------|--------|
| `server.enable` | 是否启用 OneBot WebSocket 服务 | `true` |
| `server.url` | OneBot WebSocket 路径 | `/pub/onebotSocket` |
| `timeout` | 超时时间（秒） | `10` |

QQ Bot 客户端（NapCat/Lagrange 等）应连接到：`ws://主机地址:server.port/shiro.ws.server.url`
例如：`ws://localhost:20009/pub/onebotSocket`

### ~~Redis 连接问题解决~~

解决了，不用管 Redis

## 附属项目

- [yumu-docs](https://docs.365246692.xyz/) 帮助文档

## 相关项目

本项目参考以下项目，或是使用了以下项目的 API：

- [rosu-pp](https://github.com/MaxOhn/rosu-pp) rosu：提供了 osu!pp 计算模块, 用于计算 osu! 谱面的星级和表现分
- [rosu-pp-java](https://github.com/Apeuriox/rosu-pp-java) rosu-pp-java：提供最新的基于 rosu 的 jar 包（因为 rosu 更新速度较慢）
- [onebot11](https://onebot.dev) 提供了机器人协议标准, 用于与 QQ 机器人通信
- [diving-fish](https://www.diving-fish.com/maimaidx/prober/#Tutorial) 水鱼查分器：提供了 maimai、chunithm 的账号数据和成绩
- [Lxns-Network](https://maimai.lxns.net/docs) 落雪咖啡屋：提供了部分 maimai、chunithm 的歌曲信息和外号库
- [bilibili-API-collect](https://github.com/SocialSisterYi/bilibili-API-collect/) ~~哔哩哔哩 - API 收集整理：提供了 bilibili 的部分 API 信息~~ R.I.P.
- [PP+](https://github.com/Syriiin/difficalcy-performanceplus) PP+：提供了表现分加功能的算法

## Star History

<a href="https://www.star-history.com/?repos=yumu-bot%2Fyumu-bot&type=date&releases=&legend=bottom-right">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=yumu-bot/yumu-bot&type=date&theme=dark&legend=bottom-right" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=yumu-bot/yumu-bot&type=date&legend=bottom-right" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=yumu-bot/yumu-bot&type=date&legend=bottom-right" />
 </picture>
</a>
