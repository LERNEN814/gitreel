# GitReel（暂定名）— 原生 Android 短视频式 GitHub 发现客户端设计文档

> **状态**：待最终批准（已完成独立架构盲审并合入拍板结论）
> **日期**：2026-12-27
> **目标代码库路径**（批准后创建）：`E:\Project\gitreel`（文档届时同步归档至 `docs/superpowers/specs/2026-12-27-gitreel-android-design.md`）

---

## 1. 背景与设计意图（Why）

参考产品 `songoao25/gitgit` 验证了“像刷短视频一样竖屏浏览 GitHub 仓库”的产品形态：一屏一仓、图文卡片（媒体轮播 + 钩子句 + 摘要 + 数据 + 右侧高频操作轨 + README 详情）非常适合碎片化发现开源项目。

但在实际体验与对 `gitgit`（v397）源码深度审计后，发现其核心瓶颈难以通过小修小补根治：

1. **WebView 壳与单体前端包袱**：原版 Android APK 仅为 WebView 壳，加载 771 KB 单体 JS + 459 KB 397 代叠层 CSS + 681 KB 单体 `feed.json`，安卓端被迫开启降级模式仍存在掉帧与回流（如 `squircleFallback` 同步测量、每卡停稳触发全量重绘与 Canvas 重复拉图抽色）。
2. **刷新阻塞于串行网络链路**：下拉/点按刷新会阻塞等待多跳接口与 2 秒串行限流间隔；实时搜索到的新仓缺少 README 媒体，落地后再现爬 `README.md` 重写 DOM 造成画面跳变。
3. **热门马太效应严重**：实测原版 420 仓静态池中 **90.7%（381 仓）>1 万 Star，中位数 51,509 Star，2,000 Star 以下的新锐好项目为 0**；客户端口味乘数被锁死在 `0.4~1.5`，已看项仅打 `0.35` 折，缺乏个人定向召回与长周期冷却，导致用户反复刷到同一批熟面孔。
4. **协议与架构边界**：原仓使用 `MITNC-1.0` 协议且原生端源码未开源。从零做 **Clean-Room 原生 Android 重写**，可完全摆脱历史技术债与衍生协议耦合，按原生短视频播放器的工程标准重新搭建体验。

---

## 2. 目标、非目标与反目标

### 核心目标（Goals）
- **真短视频级流畅度**：原生 `VerticalPager` 60/120fps 顺滑切卡、低触摸延迟、操作跟手；下拉刷新 / 频道切换实现 **0ms 热缓冲秒切**，网络拉取与媒体解码全在后台静默预热。
- **高信噪比图文推送**：保留“一屏一仓”的图文卡片展现形式；推到眼前的每张卡片都已具备有效媒体（演示视频/GIF/截图/OG）、干净中英文钩子、精简摘要与预计算主色，绝不出现半成品闪跳。
- **真正千人千面、不重复倒腾热门**：通过“分层分片公共大池（反万星垄断）+ 显式自定义雷达 + 登录后个人 Star/关注图谱召回 + 本地 30 天曝光强冷却 + 可调探索/挖宝滑杆”，让用户持续挖到契合口味的新锐与长尾项目。
- **清爽统一的原生视觉 + 克制极客粒子底**：深色优先（兼顾浅色与跟随系统）、高可读卡片排版、单图层低功耗 Canvas 极客粒子背景（随当前项目语言/主题色微染，可开关），交互克制不花哨。
- **零常驻服务器成本**：云端仅依赖免费 GitHub Actions 生成静态分片（可选附带极薄免费 Cloudflare Worker 媒体加速）；账号体系走 GitHub OAuth Device Flow，无需自建用户后端。

### 明确非目标（Non-Goals — 首版不做）
- 不做科技资讯流（News）、不做 GitCode 分区、不做站内评论/社区审核系统、不做会员付费/捐赠弹窗。
- 不做 iOS / 桌面端 / Web 端（聚焦打穿原生 Android 体验）。
- 不做服务端协同过滤或上传用户隐私行为画像（口味模型与浏览历史 100% 留存本机）。

### 反目标（Anti-Goals — 即使功能跑通也算失败）
- **禁止**下拉刷新或切换已访问频道时让用户面对转圈/白屏等待 GitHub API 返回。
- **禁止**先把无图/未清洗的原始仓库塞到首屏，再现场爬 README 把界面闪成另一副样子。
- **禁止**在公共默认推荐流中让 >10k Star 老项目长期霸屏（占比不得超过硬上限 20%）。
- **禁止**为了粒子或动画牺牲帧率或文字对比度（背景粒子造成掉帧、发热、或正文对比度低于 4.5:1 即视为失败）。
- **禁止**复制 `songoao25/gitgit` 的任何源码、样式表、美术资源或文案字符串（严格 Clean-Room 重写）。

---

## 3. 技术方案对比与选型（Approaches）

在明确“原生 Android + 保留图文展示 + GitHub Actions 预构建池 + 强化个性化 + 极客粒子底”后，评估了三种架构方案：

| 方案 | 核心做法 | 优点 | 取舍与风险 | 结论 |
|---|---|---|---|---|
| **方案 1：全 Jetpack Compose + 预富化分片 Actions 管道（可选极薄 CF Worker 加速）** | 客户端纯 Kotlin + Compose（`VerticalPager` + `Canvas` 粒子底 + Room 双缓冲 + Coil 3 + Media3 单播放器池）；云端 GitHub Actions 定时产出 3,000～5,000+ 仓库的频道分片 JSON（含预提取媒体、中英摘要与主色） | 单一现代原生技术栈，UI/主题/手势一致性最高；冷启与刷新真 0ms；零运维成本；图文质量可控 | Compose `VerticalPager` 必须严控不可变状态、稳定 key 与仅保活相邻页，避免翻页瞬间重组掉帧 | **✅ 已选定** |
| **方案 2：混合架构（`ViewPager2` 管主 Feed + Compose 管其余页）** | 数据管道同方案 1，主竖刷换用 XML/View 体系的 `ViewPager2`（`RecyclerView` ViewHolder 回收） | 极端低端机极限连滑抗 GC 抖动略稳 | 维护 View + Compose 两套 UI 体系，主题、粒子联动、手势仲裁与迭代成本翻倍 | 放弃 |
| **方案 3：全 Compose + 极简云端索引（抓图/翻译全放手机端）** | Actions 只吐出纯仓库列表，Android 端协程现场爬 README、抽图、调翻译 | 云端脚本极简 | 手机流量与耗电高，国内直连 `raw.githubusercontent.com` 不稳定且未登录 60/h 限流极易枯竭，重演现场补图跳变 | 放弃 |

**选定结论**：采用 **方案 1**，由用户明确确认。

---

## 4. 总体系统架构

项目采用单仓多模块结构（`E:\Project\gitreel`）：
- `android/`：原生 Android 客户端（Kotlin + Jetpack Compose）
- `pipeline/`：定时数据抓取、分层配额、README 富化、增量中文化与分片发布脚本（Node.js / TypeScript，运行于免费 GitHub Actions，支持向同仓孤立 `data` 分支发布分片）
- `worker/`：可选极薄 Cloudflare Worker（~120 行，采用严格域名白名单代理：静态分片、GitHub 媒体/Raw 资源、`api.github.com` 与 `github.com/login/device/*`，零 Token 日志记录、单媒体 12 MB 流上限；用户未自建配置时客户端完全直连 + 公共分片多线路降级）

```mermaid
flowchart LR
    subgraph Cloud["零成本云端管道 (GitHub Actions 定时)"]
        GHAPI["GitHub Search / Raw README"] --> Builder["pipeline/ 分层召回 + 富化 + 增量翻译 + 预抽主色"]
        Builder --> Shards["manifest.json + shards/*.json (40-80KB/片)"]
        Shards --> CDN["GitHub Pages / jsDelivr / 可选 CF Pages"]
    end

    subgraph Optional["可选极薄加速层 (用户自建, 未配置则直连)"]
        CFW["worker/ Cloudflare Worker\n(白名单: 分片/媒体/api.github/device-auth, 零日志)"]
    end

    subgraph Android["原生 Android App (Kotlin + Compose)"]
        Sync["SyncEngine (多线路竞速 + 后台补货)"]
        Personal["PersonalRecall (自定义雷达 + Device Flow 登录后 Star/关注图谱 + 后台 README 富化)"]
        Room[("Room SQLite\n仓库缓存 / 热缓冲队列 / 30天冷却 / 口味表 / 雷达")]
        Ranker["LocalRanker (梯队偏好 + 多信号口味 + MMR + UCB探索)"]
        Media["MediaPreloader (Coil 3 提前2卡解码 + Media3 单ExoPlayer池)"]
        UI["Compose UI (Canvas 粒子底 + VerticalPager + 卡片 + 详情Sheet)"]
    end

    CDN --> Sync
    GHAPI -.->|用户5000/h额度或公开查询| Personal
    GHAPI -.->|直连优先, 失败降级| CFW
    CFW -.-> Media
    Sync --> Room
    Personal --> Room
    Room --> Ranker
    Ranker --> UI
    Ranker --> Media
    Media --> UI
    UI -->|停留/Star/Fork/快划/不感兴趣| Room
```

---

## 5. 云端分片图文池设计（`pipeline/`）

### 5.1 仓库规模与反马太效应分层配额
彻底解决原版 420 仓且 90.7% 为万星老项目的顽疾：
- **总池目标**：**3,000～5,000 个活跃优质仓库**（增量滚存，单次运行仅对新增或超 7 天未更新的仓库执行 README 富化与增量翻译，控制在 GitHub Actions 免费额度内，单次运行 ≤ 8 分钟）。
- **三档硬性梯队配额（每次构建强约束）**：
  1. **新锐黑马（`tier = "gem"`）—— 目标占比 ~40%**：`50 <= stars < 2,000`，且满足近 60 天创建或高星速（`stars / age_days >= 3`），且近 30 天有推送。专门挖掘被大榜单淹没的高质量新项目。
  2. **上升佳作（`tier = "rising"`）—— 目标占比 ~40%**：`2,000 <= stars < 10,000`，近 30 天活跃推送。
  3. **经典标杆（`tier = "classic"`）—— 硬上限 ≤ 20%**：`stars >= 10,000`，近 30 天活跃推送，按高活跃度与高媒体质量筛选，**严禁挤占前两档配额**。
- **垃圾过滤**：硬过滤 fork/archived/disabled、无 description、纯导航/合集类仓库（如 `awesome-*`、`*-list`、面试题/代理列表/招聘合集等）。

### 5.2 频道分片与数据契约（Schema v1）
不再下发 681 KB 的单一大 JSON，改为**轻量清单 + 按需拉分片**：
- `manifest.json`（~3 KB）：
  ```json
  {
    "schema_version": 1,
    "revision": 2026122714,
    "generated_at": "2026-12-27T14:00:00Z",
    "shards": {
      "recommend": { "path": "shards/recommend.json", "sha256": "...", "count": 300, "bytes": 72000 },
      "gems":      { "path": "shards/gems.json",      "sha256": "...", "count": 300, "bytes": 70000 },
      "ai":        { "path": "shards/ai.json",        "sha256": "...", "count": 250, "bytes": 62000 }
    }
  }
  ```
- 默认分片列表：`recommend`（综合）、`gems`（黑马新锐）、`rising`（飙升佳作）、`ai`（AI/Agent）、`tools`（开发工具/CLI）、`selfhosted`（自托管）、`mobile`（Android/iOS/Flutter）、`systems`（系统/内核/嵌入式）、`fun`（好玩/游戏/创意），以及语言分片 `python`、`typescript`、`rust`、`go`、`kotlin`、`cpp`。
- 单条仓库 Schema（精简、无冗余字段，支持相对路径 `@` 压缩）：
  - 身份：`id`（数值型稳定主键，防改名重复）、`full_name`、`owner`、`name`、`avatar_url`
  - 指标：`stars`、`forks`、`language`、`license`、`topics`（最多 6 个规范化 tag）、`created_at`、`pushed_at`、`tier`（`gem|rising|classic`）、`quality_score`、`velocity_score`
  - 图文内容（全部在云端预富化）：
    - `hook_en` / `hook_zh`：一句话核心定位（≤ 80 字，过滤徽章/版本号/Trending 吹嘘句）
    - `summary_en` / `summary_zh`：2～3 句结构化说明（是什么 / 解决什么问题，去重不与 hook 重复，≤ 220 字）
    - `install_cmd`：安全校验后的一键安装命令（拦截 `curl|sh`、`sudo`、占位符 `<your_key>`）
    - `media`（最多 5 项）：`[{ "type": "video"|"gif"|"img", "url": "...", "kind": "demo"|"shot"|"arch"|"og", "w": 1280, "h": 720, "bytes": 420000 }]`
      - 优先顺序：演示视频 > 演示 GIF（体积 ≤ 6 MB 优先，过大标记 `heavy: true` 供客户端弱网降级静帧）> 清晰截图 > 架构图 > GitHub OG 图（兜底永不空）。
    - `accent_rgb`：云端从主封面或语言色预计算好的 3 元组 `[r, g, b]`（**端侧 0 抽色开销、0 重复下载图片**）。
    - `homepage`（可选，HTTPS 校验）、`default_branch`。

### 5.3 云端增量翻译、主色提取与首装离线种子策略
- **云端增量中文化（用户已拍板：方案 A）**：
  - `pipeline/` 维护持久化缓存（以 `repo_id + content_hash` 为键，存放在 Actions Cache / `data` 分支状态文件中），只对新增或内容变更的仓库执行富化。
  - 中文钩子与摘要生成优先级：**① 仓库自带中文 README（`README.zh-CN.md` / `README_CN.md` 等）→ ② 可配置的 OpenAI 兼容 LLM API（通过 GitHub Actions Secrets 注入 `LLM_BASE_URL` / `LLM_API_KEY` / `LLM_MODEL`，按结构化 JSON 批量输出 `hook_zh` 与 `summary_zh`）→ ③ 未配置 Key 或接口异常时降级为规则清洗 + 保留英文原文**，绝不因翻译失败阻塞分片发布。
- **云端预抽主色**：构建阶段对主封面图采样（或按语言色板兜底）生成 `accent_rgb`，端侧零抽色计算、零重复下载图片。
- **首装内置离线种子包（我们的工程决策）**：
  - 本地运行 `pipeline/` 产出真实富化后的种子分片（约 150～200 仓、~200 KB）内置到 `android/app/src/main/assets/seed/`。
  - 首次安装启动时直接导入 Room，**即使断网、国内直连受阻、或用户尚未把 `pipeline/` 推到自己的 GitHub 仓库，冷启 100ms 内即可满帧开刷**；线上分片地址通过 `BuildConfig` 占位与设置页自定义镜像随时切换，Actions 定时构建发布到同仓孤立 `data` 分支（供 GitHub Pages / jsDelivr / Raw 多线路读取）。

---

## 6. 个性化推荐与零卡顿推送引擎（端侧 Kotlin + Room）

### 6.1 双缓冲队列与 0ms 刷新机制
彻底根治刷新转圈卡顿：
- **热缓冲队列（`feed_queue` 表）**：每个频道与自定义雷达维护独立队列与游标。App 在后台始终确保当前频道前方至少有 **15 张已富化、已排好序**的候选卡；当剩余 `< 8` 张时，在协程后台静默触发补货（绝不在用户手指滑动过程中写主线程或重建列表）。
- **下拉刷新 / 点击当前频道**：
  - **0ms 立刻响应**：直接从后台已准备好的新批次（或重排后的未读高新锐候选）无缝切换到新首卡，同时给出轻触觉反馈与非阻塞轻提示（如“已更新 12 个项目”）。
  - 网络同步（查 `manifest.json` 增量分片 + 触发个人图谱增量拉取）完全异步在后台跑，拉到的新项目进入下一批热缓冲（绝不阻塞本次刷新动画，也绝不突然顶掉用户正在看的卡片）。
- **冷启动路径**：App 启动 → 优先从 Room 读取上次缓冲首卡（**< 100ms 首帧可交互**）→ 后台静默核验 `manifest.json` 是否有新 revision 并增量更新。首次安装无缓存时，并发竞速拉取 `manifest.json` + 仅拉 `recommend.json` 单片（~70 KB），首卡秒出，其他频道按需或空闲预取。

### 6.2 三路混合召回（打破“公共池千人一面”）
1. **分片公共池召回**：根据用户当前频道与已订阅兴趣，拉取对应分片进入本地 Room 候选库。
2. **显式自定义雷达召回（Custom Radars）**：
   - 用户可在顶栏 `+雷达` 或搜索页一键把任意组合保存为自己的专属频道/混排源（支持：`语言` + `Topic` + `关键词` + `Star 区间`，例如“Kotlin + compose，50~5000 Star”）。
   - **未登录策略（我们的工程决策）**：未登录时，自定义雷达默认**0 网络延迟直接从本地 Room 公共大池（3,000～5,000 仓）实时筛选重排**，彻底避免共享出口 IP 撞 60 次/小时限流；同时提供显式“在线扩展捞取”按钮按需尝试。
   - **已登录策略**：后台协程通过串行节流队列调 GitHub Search（30/min 间隔保护），**后台预拉取并解析 README 媒体 + 摘要 + 主色，全部就绪存入 Room 后才放入该雷达队列**，保证自定义雷达刷起来同样“有图不跳变”。
3. **登录后个人图谱召回（绑定 GitHub 账号自动开启）**：
   - 使用用户个人 OAuth Token（5,000 次/小时核心额度 + 30 次/分钟搜索额度），后台 WorkManager/协程低频分析：
     - 用户最近 Star 的 50 个仓库 → 提取高频细分 topics / 语言，定向捞取相似长尾黑马仓；
     - 用户关注的开发者（Following）→ 捞取其新发布或近期活跃仓库；
     - 同样遵循**“后台先完成 README 富化入 Room → 再入队混排”**铁律，并标注轻来源标签（如“与你 Star 相似”“关注作者新作”）。

### 6.3 排序公式、强冷却与防信息茧房
- **硬性曝光冷却（30 天去重）**：
  - 凡是在屏幕上停留 ≥ 1.5s 或被主动划过的仓库，写入 Room `seen_history(repo_id, seen_at)`。
  - **30 天内硬过滤不再重复推送**（不再像原版只是 `* 0.35` 导致高星老项目死灰复燃）。若某个极小众自定义雷达确实全部刷空，才按最久未看顺序回退并轻提示“该雷达近期项目已刷完，以下为回顾”。
- **多信号实时口味模型（全部存本机 Room，30 天半衰期衰减）**：
  - 显式正向：Fork `+3.0`、Star `+2.5`、复制安装命令 `+2.0`、稍后看 `+1.5`、展开详情 `+1.0`、完整翻完多图轮播 `+0.8`
  - 隐式信号：停留 ≥ 6s `+0.5`、1.2s 内快速划走 `-0.2`
  - 显式负向：取消 Star `-1.2`、长按“不感兴趣” `-2.5`（当前仓库永久屏蔽 + 对应话题/语言降权）、屏蔽作者/关键词（硬过滤）
  - 同时更新 `lang_weight`、`topic_weight`、`owner_weight`、`tier_weight`（自动学习用户更偏爱黑马还是成熟仓）。
- **单卡综合得分公式**（让个性口味真正能“扳动”热门分）：
  $$\text{Score} = \text{BaseQuality} \times \text{TierFactor} \times \text{TasteFactor} \times \text{Freshness} \times \text{Jitter}(0.92..1.08)$$
  - `TasteFactor` 范围放宽至 **`0.25 ~ 3.2`**（原版仅 `0.4 ~ 1.5`），确保强匹配用户兴趣的 300 Star 黑马能稳稳压过不相关的 5 万 Star 老仓。
  - `TierFactor` 由用户滑杆 **「热门稳妥 ↔ 小众挖宝」**（5 档）直接控制：默认偏向中档平衡（40% 黑马 / 40% 上升 / 20% 经典），拉向“挖宝”可将黑马权重提至 70%+。
- **MMR 多样性重排 + 有界探索位**：
  - 同一作者永不相邻；最近 3 张内同语言惩罚 `×0.82`，共享话题惩罚最高 `-35%`。
  - 每隔 $N$ 张卡（由用户滑杆 **「按我口味 ↔ 跨界探索」** 控制，默认 $N = 5$，冷启动期 $N = 3$）插入 1 张**“高增速 + 用户尚未接触过的领域”**探索卡，避免陷入信息茧房。
  - 每张卡保留透明的“为什么推荐我”解释（长按或详情页可看，如“命中雷达 `rust-cli` · 近 7 天涨星快”）。

---

## 7. 原生 Android 客户端设计与流畅度工程（`android/`）

### 7.1 技术栈与环境基线（我们的技术选型）
- **语言与构建**：Kotlin 2.1+、Gradle Kotlin DSL（Version Catalog `libs.versions.toml`）、`compileSdk = 36`、`targetSdk = 35`、`minSdk = 26`（适配本机 JDK 17 + Android SDK 35/36/37 环境）。
- **UI**：Jetpack Compose BOM + Material 3（完整自定义深浅色 Token，非默认紫色主题）+ Edge-to-Edge 全屏安全区适配。
- **状态与并发**：单向数据流（UDF）+ `ViewModel` + Kotlin Coroutines / `StateFlow`，列表项模型严格标注 `@Immutable`。
- **数据与网络**：Room（SQLite WAL 模式）+ DataStore Preferences + OkHttp 4 + Kotlinx Serialization + Android Keystore 加密存储 OAuth Token。
- **媒体引擎**：
  - **Coil 3**（图片 + GIF/WebP 原生 `ImageDecoderDecoder` / 降采样至舞台实际像素尺寸，防止 10 MB 原始 GIF OOM 或主线程卡顿）。
  - **Media3 ExoPlayer**（全局仅维护 **1 个复用播放器实例**，仅绑定到当前停稳页的当前视频 slide；用户手指刚触发垂直拖动或退后台即刻 `pause()`，滑稳后 `play()`，零多视频争抢硬件解码器）。

### 7.2 竖刷引擎与手势低延迟规范
- **主竖刷流**：Compose `VerticalPager`，参数严格约束：
  - `beyondViewportPageCount = 1`（内存中永远只保留 `i-1 / i / i+1` 共 3 个 Composable 卡片，彻底告别原版 28 卡驻留 DOM 的内存/布局爆炸）。
  - `key = { items[it].id }` 保证重组最小化；卡片内容与动态状态（Star 数、背景粒子进度）拆分为独立重组作用域，滑动时**不触发卡片正文重组**。
  - 自定义低门槛跟手 Fling：`snapPositionalThreshold = 0.28f` + 紧致临界阻尼弹簧（`Spring.DampingRatioNoBouncy`, `Spring.StiffnessMediumLow`），轻拂即干脆翻页，无粘滞感、无多余回弹晃动。
- **媒体提前两卡预热（Media Pre-warmer）**：
  - 当页 `i` 停稳时，后台协程立即对 `i+1`、`i+2` 的首张封面图发起 Coil `imageLoader.enqueue(...)` 预解码进内存缓存；若 `i+1` 首图是视频，预热其缩略图并预缓冲前几百 KB 元数据。用户上滑到达 `i+1` 时画面已就绪，真正做到“滑到即见”。
- **清晰的手势分区（绝不打架）**：
  - 卡片顶部 3:2 媒体舞台有多张 slide 时，内部 `HorizontalPager` 优先响应横滑切图（支持轻敲左/右边缘快切，无复杂自动轮播抢焦点，仅视频自动静音循环播放）。
  - 频道切换通过顶部紧凑频道条点选（点击瞬切且带平滑底线跟随）+ 卡片信息区边缘横滑（可选，优先级低于图片轮播）。
  - 双击媒体区 = 立即乐观 Star（伴随 `HapticFeedbackType.LongPress` 轻震 + 图标瞬态缩放，无需等待网络）；长按卡片 = 快捷操作 Sheet（不感兴趣 / 减少此类 / 屏蔽作者 / 稍后看 / 为什么推荐我）。

### 7.3 视觉设计与极客粒子氛围背景
- **保留并打磨原版图文卡片布局**（去除历史补丁的视觉割裂，统一为清晰现代的深色极客风，同时提供完整浅色与跟随系统）：
  - **深色基调**：画布深炭黑 `#0B0E14`、卡片/浮层 `#131924`、次表面 `#1C2433`、1dp 极细边框 `rgba(255,255,255,0.08)`、主文 `#F0F6FC`、次文 `#8B949E`、星标金 `#E3B341`、强调蓝 `#3B82F6`。
  - **浅色基调**：画布 `#F5F7FA`、卡片 `#FFFFFF`、次表面 `#EAEFF5`、主文 `#111827`、次文 `#57606A`。
  - **卡片视觉层次**：
    1. 顶部极简透明顶栏：左侧频道横滑条（`推荐 · 黑马 · AI · 工具 · +雷达`），右侧仅留 **搜索** 与 **头像/我的** 两个图标按钮（信息密度减半，给内容让路）。
    2. 中上部统一 **3:2 圆角媒体舞台**（16dp 圆角，无重阴影，加载中用低对比骨架过渡，失败优雅降级为干净的等宽排版封面卡，永不留黑框）。
    3. 下部紧凑信息栈（右侧给操作轨留出清晰安全边距）：`@owner ›` → 粗体仓库名 → **最醒目的一句话中文钩子** → 最多 2 行精简摘要 → 单行等宽对齐数据条（`★ 1.8k · ⑂ 210 · ● Rust · 3天前`）→ 最多 3 枚轻标签（含“新锐黑马”标识）。
    4. 右侧极简竖轨（无厚重圆底）：作者头像（含快捷 `+` 关注）、Star（金色实心激活）、Fork、稍后看、分享。
- **极客粒子氛围背景（`GeekParticleBackground`）**：
  - 位于整个 `VerticalPager` 底层的单一 Compose `Canvas`，在独立 `graphicsLayer` 中绘制：
    - 32～42 个微粒子缓慢漂移 + 近距离极细连线（类似轻量拓扑节点/代码星图），粒子与极淡顶部微光采用当前仓库的 `accent_rgb`（随 `VerticalPager` 的 `currentPageOffsetFraction` 平滑插值变色，彻底替代重型渐变重绘）。
  - **性能与可读性硬约束**：
    - 预分配 `FloatArray` 坐标与速度池，渲染循环 **0 对象分配**，单帧绘制耗时 < 0.8ms；
    - 透明度严格封顶（深色模式下粒子与连线 ≤ 18% 透明度，浅色模式 ≤ 12%），确保卡片正文对比度远超 WCAG AA 标准；
    - 自动监听生命周期与系统“减弱动画/省电模式”，退后台立刻暂停帧循环；设置页提供三档开关：**关闭 / 克制（默认）/ 极客**。

### 7.4 页面结构与核心功能闭环
1. **首页信息流（Home Feed）**：竖刷主舞台 + 频道切换 + 首次启动轻量 1 步冷启动兴趣选标签（可一键跳过，选中即刻种下初始口味，拒绝一上来全是千篇一律的默认推荐）。
2. **仓库详情层（`ModalBottomSheet` 可拉至全屏）**：
   - 完整钩子与结构化摘要、多图画廊、**一键复制安装命令**、推荐理由说明、前往 GitHub / 主页、Star / Fork / 稍后看。
   - **完整原生 Markdown README 与中译切换（用户已拍板：方案 A）**：优先自动检测并一键切换仓库自带中文 README（`README.zh-CN.md` 等）；对无官方中文版的英文 README，支持用户在设置中配置 **BYOK（OpenAI 兼容 API Base URL + API Key + Model，如 OpenAI / DeepSeek / 硅基流动）** 或走自建 Cloudflare Worker 转发按块翻译并本地缓存；未配置 Key 时直接流畅阅读原版 Markdown（不引入 30 MB Google ML Kit，100% 适配国内环境）。
3. **搜索页（Search）**：输入时先秒出本地 Room 缓存匹配，回车查实时 GitHub Search；智能识别 `owner/repo`、`@user`、`topic:`、`language:`、普通关键词；**支持一键“存为自定义雷达”**，把搜索直接变成长期追更频道。
4. **作者主页（Author Profile）**：头像/简介/关注数/一键关注 + 仓库作品列表（点任意项目直接进入同构竖刷浏览）。
5. **我的与个性化中心（Profile & Settings）**：
   - **GitHub 账号授权（用户已拍板：方案 A）**：
     - 主路径为 **Classic OAuth App（Device Flow）**，申请 `public_repo` + `user:follow` 权限（与 `gitgit` 一致，App 内直接完成真实 Star / Fork / 关注与个人图谱召回，Token 长期有效且零自建后端；Client ID 通过 `BuildConfig` 与设置页可配置）。
     - **附带快捷 PAT（Personal Access Token）登录入口**：支持直接粘贴 GitHub PAT 加密存入 Android Keystore，方便个人零配置秒连与真机开发验证。
   - **未登录交互边界（我们的工程决策）**：**稍后看（Watch Later）** 永远是 100% 本机收藏，未登录随时可用；**Star / Fork / 关注** 严格对应真实 GitHub 动作，未登录时点击（含双击媒体 Star）直接弹出轻量登录 Sheet，登录完成后自动续接执行，不混用“假本地 Star”也不产生登录后合并冲突。
   - **我的收藏与记录**：我的 Stars、稍后看、浏览历史（可重温 30 天内已冷却项目）。
   - **推荐偏好工作台**：
     - 两个直观滑杆：**「热门稳妥 ↔ 小众挖宝」**、**「按我口味 ↔ 跨界探索」**；
     - 管理已订阅话题/语言、自定义雷达增删改、可视化查看当前学到的 Top 口味标签（支持手动增减权重或一键重置）、屏蔽作者与屏蔽关键词列表。
   - **外观、翻译与网络**：深色/浅色/跟随系统、极客粒子背景档位、BYOK 翻译/LLM 接口配置、网络线路设置（自动 / 直连 / 自定义自建 Worker 加速域名）。

---

## 8. 留给实施者的边界（What's Left to the Builder）

以下工程细节在实施计划与编码阶段由实现者直接确定，无需反复打扰用户：
- 依赖注入具体选用手工 AppContainer 或 Hilt（偏好轻量无过多注解编译开销的方案）。
- Markdown 原生渲染库具体选型（如 `multiplatform-markdown-renderer` / `compose-markdown` 或基于 CommonMark 的轻量 Compose 渲染器）。
- Gradle 依赖版本精确锁定（按当前可用稳定版本写入 `libs.versions.toml`）。
- 单元测试、Room 迁移测试、排序算法单测（验证 30 天冷却、梯队配额、MMR 不连同作者）与真机/模拟器流畅度基准测试脚本的具体组织。
- `pipeline/` 在 GitHub Actions 中的 cron 频率（默认每 2 小时增量构建一次，兼顾新鲜度与 Actions 额度）。

---

## 9. 本次设计中由我们代作的默认决策清单（供审阅确认）

以下工程与产品边界由我按最佳实践先行收口，你阅读文档时如有任何一项想改，直接告诉我即可：

1. **项目暂定名与包名**：暂定名 **GitReel**，仓库目录 `E:\Project\gitreel`，Android 包名 `dev.gitreel.app`，开源协议为标准 **MIT License**（完全 Clean-Room 重写）。
2. **Android SDK 基线**：`minSdk = 26`（Android 8.0+），`compileSdk = 36`，`targetSdk = 35`（精准匹配本机已安装的 JDK 17 与 Android SDK 35/36/37）。
3. **首装内置离线种子包 + Actions 发布流**：本地先跑 `pipeline/` 生成一份 ~150～200 仓的真实富化种子包内置到 APK `assets/seed/`，确保首次安装即刻断网/免配置满帧开刷；Actions 工作流默认配置为推送分片至同仓孤立 `data` 分支（后续推到你的任意公开 GitHub 仓库即可生效）。
4. **自建 `worker/` 的国内代理边界**：当用户配置了自建 Cloudflare Worker 加速域名时，Worker 除分片与媒体外，同时以严格域名白名单透传 `api.github.com`、`raw.githubusercontent.com` 和 `github.com/login/device/*`（零日志、不落盘 Token），让国内环境从登录、搜索到看图全链路丝滑；未配置时全链路走直连 + 多镜像降级。
5. **未登录时的自定义雷达与收藏语义**：
   - 自定义雷达在未登录时默认**直接秒搜本地 3,000～5,000 仓 Room 大池**（不撞 60/h 限流），登录后自动解锁实时 GitHub Search 与个人 Star/关注图谱后台富化召回。
   - **稍后看**永远是本地收藏（登录与否均可一键用）；**Star / Fork / 关注** 严格对应真实 GitHub 动作，未登录点击时直接唤起登录并在登录后自动续接，避免假本地 Star 与合并冲突。
6. **冷启动引导与媒体轮播策略**：首次安装给一页极简“选 3 个感兴趣方向”种下初始口味（可一键跳过）；卡片内图片/GIF 默认不自动轮播抢焦点（仅演示视频自动静音循环），优先保证安静阅读与满帧省电。
