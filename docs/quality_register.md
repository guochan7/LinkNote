# LinkNote 缺陷与验证记录

记录可复现的缺陷、测试涉及的提交和实际结果。2026-11-28 的初始核对以本地 `f3f04a3` 为准。缺陷修复后补记修复提交、复测方式和结果，再更新 [需求与验收对照表](requirements_traceability.md)。

## 缺陷状态

| 编号 | 状态 | 影响和处理顺序 | 关联条款及用例 |
| --- | --- | --- | --- |
| [DEF-001](#def-001) | 本地修复已验证 | 在写入前发现外部 Markdown 的字段冲突，保留原文件和引用。 | N06、§5.5、T03、T14 |
| [DEF-002](#def-002) | 本地修复已验证 | HTML 代码示例保留字面内容，普通双链照常解析、跳转和改写。 | N04、N06、§6.1、T07、T14 |
| [DEF-003](#def-003) | 本地修复已验证 | 源码的递归扫描在校验 UUID 前排除笔记库根目录的 `assets/` 子树。 | N01、§5.5、T04、T34 |

需求细节和原验收用例以 V1.2 计划书为准。[开发计划书](linknote_v1_2_development_plan.md)

### DEF-001

外部 YAML 的 `id` 和 `type` 在重命名时被覆盖。用以下 `legacy.md` 样例复现。

```markdown
---
title: Legacy note
id: external-citation-23
type: research-article
custom: preserve-me
---
# 外部笔记正文
```

1. 打开该文件，用「重命名」把标题改为 `Renamed`，文件名栏输入 `renamed`。确认影响清单并执行。
2. 查看 `renamed.md` 的 YAML。`f3f04a3` 上的后台复现走了同一 `NoteRenameService`，两个原值均被替换，`custom` 仍在。
3. 修复后复测外部数据保护，并与已有 LinkNote 笔记作对照。保护场景验收原文件、字段和正文，成功重命名场景验收重开、同一 UUID、双链和反链。需要迁移字段时，按评审通过的映射验证原值可追溯。

`353fb43` 在生成重命名清单时检查会被改写的 `id`、`type`，遇到冲突直接提示字段。后台桌面测试从搜索结果进入重命名，确认两份原文件、搜索结果和图谱关系正确。存储回归同时确认外部笔记的正文仍能保存，原有字段保留。[存储入口](../src/main/java/linknote/storage/MarkdownNoteRepository.java) · [设计决定](design_decisions.md#dec-002)

### DEF-002

行内 HTML `<code>[[B]]</code>` 中的内容被提取为双链。以一篇名为 B 的笔记作对照，将下面一行写进 A。

```markdown
正常链接 [[B]]，HTML 示例 <code>[[B]]</code>，Markdown 代码示例 `[[B]]`。
```

1. 在 `f3f04a3` 上，直接以 `before <code>[[B]]</code> after` 调用 `MarkdownPreview.wikiReferences`，观察到一条已提取引用。
2. 修复后，A 的正常段落链接仍能跳转。行内 HTML 按现有的转义规则显示，Markdown 代码示例保持原样。索引只提取普通段落中的一处引用。
3. 重命名 B 后检查 A，只有普通段落里的引用发生改写。验收同一解析规则在预览、反链和重命名中的行为，并加一组 HTML 块与围栏代码的对照。

`353fb43` 让预览与索引共用对行内 HTML 的处理。测过嵌套标签、空元素、HTML 块及相邻的普通链接，也检查了标题或单元格中的未闭合标签对下一区域的影响。桌面流程已验证保存、搜索目标、改名与重开时，普通引用更新，HTML 代码示例保留。[Markdown 解析入口](../src/main/java/linknote/ui/MarkdownPreview.java) · [JavaFX 测试](../src/test/java/linknote/DesktopSmokeTest.java)

### DEF-003

`MarkdownNoteRepository.scan()` 会递归读入笔记库根目录 `assets/` 子树里的 `.md`。用包含一份普通笔记和一份附件的目录复现。

```text
test_vault/
  ordinary.md
  assets/
    attachment.md
```

1. 在 `f3f04a3` 上，用笔记库根目录初始化 `MarkdownNoteRepository`。`scan()` 的结果包含 `assets/attachment.md`。当前应用的 `scanFolder()` 读取单层目录，该测试中的附件未进入单层列表。
2. 修复后，把附件样例改为带普通笔记相同 UUID 和独有关键词的文件。递归扫描应保留普通笔记，无重复 UUID 报错，独有关键词也不能进入基于这一扫描结果的搜索或索引。
3. 同时复测 `.linknote/`、临时文件和正常笔记子目录。用例以笔记库根目录的 `assets/` 规则为准。

`353fb43` 的存储集成测试使用同一份递归扫描结果构建目录、搜索和链接索引。根目录附件中的重复 UUID 未影响正常笔记，附件专有词和引用也未进入结果。普通笔记子目录及其内部的 `assets/` 目录按原有规则读取。[目录扫描入口](../src/main/java/linknote/storage/MarkdownNoteRepository.java) · [存储测试](../src/test/java/linknote/NoteStorageTest.java)

## 联动验收场景

以用户的实际任务组织联动验收，记录起始文件、操作顺序、界面反馈和盘上结果。日常开发选与改动相关的场景。阶段和发布验收使用该版本的代表性完整流程。以下是场景定义，实际通过范围见 [验证记录](#验证记录)。

| 真实情境 | 从入口到结果的操作 | 验收要观察的结果 | 相关需求或用例 |
| --- | --- | --- | --- |
| 整理课程笔记 | 新建 A 并写入指向 B 的双链，保存后看反链和图谱。从搜索结果打开 B 并重命名。退出重开，再从 A 点击链接。 | 新文件名与引用路径正确，B 的 UUID 一致。新标题能搜到，反链和图谱仍指向 B。 | N02、N04–N08、T14、T17 |
| 编辑期间文件被外部修改 | A、B 已有关联时，修改 A 的正文，并在另一编辑器修改磁盘上的 A。尝试保存及切换，选择继续编辑。另走一次在重命名确认界面外部修改引用文件的流程。 | 冲突提示可操作，磁盘外部修改和编辑区草稿同时保留。失效的重命名清单停止提交。重新加载后，搜索和图谱与实际保存的文件一致。 | N02、N06、T13、T35、T36 |
| 读论文后写相关工作 | 新建 Paper，填作者和方法，保留未知的 DOI，写正文并保存。重启后搜索并打开，再用一篇普通 Note 链接它。 | 已填写的字段、未知状态和正文都能重开，普通 Note 的链接可跳转，Paper 反链可回到写作草稿。 | P01、V04、N04、N05、N08、T02、T17 |
| 发带图片的笔记给组员 | 导入两张来自不同目录的同名图，验预览，保存并导出。组员在另一台电脑解压到含中文或空格的目录后离线打开。 | 两张图内容正确，包内 Markdown 使用可解析的相对路径。另试缺图情形，检查提示和原有分享包。 | N12、V09、T39–T41 |
| 在代码笔记里使用本地补全 | 在五种语言的围栏中采纳基础词和函数，另在无标记围栏试块内名称、配对和缩进。继续编辑，保存并重开，再检查普通段落、行内代码、取消候选和切换笔记。 | 采纳只替换当前前缀，已有后文保留，配对和缩进限于代码块。重开能看到已保存的结果，取消或切换后旧候选关闭。 | N13、V10、T42、T43 |
| 审核 AI 建议并写入笔记 | 一次用 Paper 摘要完成提取、逐项审核、保存和重开。另一次对一条公式请求补全，预览、确认插入并手动保存。用 Mock 延迟模拟切换笔记后仍收到建议。 | Paper 保留既有个人正文和未核验来源，LaTeX 保存后重开仍可渲染。过期建议无法写入当前笔记。分别记录真实调用和 Mock 的验证结果。 | A03、A09、V05、V11、T20–T24、T44、T45 |
| 管理带子目录的课程笔记库 | 从空库和已有笔记库进入，建子文件夹和 Paper，跨目录跳转和改名。删除目标，从恢复区还原。另用外部改动和索引异常复测保存。 | 文件树、正文、UUID、搜索、双链和反链与磁盘一致。冲突可另存或重载。索引失败时正文仍可回读，刷新后图谱可用。 | N01、N02、N06、Q01、T12–T16 |

验收时用测试库副本。涉及关闭应用后重开时，记录是重新创建窗口还是重新启动进程。跨机、离线、真实 API 等条件按实际观察登记。

## 验证记录

| 日期 | 提交和环境 | 操作或证据 | 结果和条件 |
| --- | --- | --- | --- |
| 2026-11-28 | `b169cf1`，本机 Windows x64 | `outputs/s1_windows_b169cf1/acceptance.txt`。后台两次运行包内 `LinkNote.exe`，确认使用包内 Java 21。 | 表格、公式、双链、反链、图谱及退出后重开通过。无预装 JDK 的另一台目标机待验。 |
| 2026-11-28 | `f3f04a3`，本机 Maven 与 JavaFX | 离线执行 `mvn -B -ntp -o '-Dlinknote.desktopSmoke=true' test`，报告位于 `target/surefire-reports/`。 | 20 项全部通过，0 失败、0 错误、0 跳过。 |
| 2026-11-28 | `f3f04a3`，本机合成数据 | 100 篇约 20 KiB 笔记，匹配全部关键词，重复 4 次。 | 搜索逻辑约 15.8–52.8 毫秒，端到端界面耗时留待目标机验收。 |
| 2026-11-28 | `f3f04a3`，本机临时测试库 | 对外部 YAML 重命名、行内 HTML 双链、附件递归扫描分别补测。 | 复现 DEF-001、DEF-002、DEF-003。 |
| 2026-11-28 | 从 `f3f04a3` 到 `353fb43`，本机样例副本 | 为三项缺陷新增定向用例，先在原实现上运行，再在修复后复跑。 | 修复前 3 项均复现预期失败，修复后 3 项全部通过。 |
| 2026-11-28 | `353fb43`，本机 Maven 与后台 JavaFX | 全量回归与桌面联动。验证搜索进入改名、冲突后回到原笔记、保存重开后的双链和图谱，以及同源递归扫描、搜索、关系的附件隔离。 | 24 项全部通过，0 失败、0 错误、0 跳过。桌面重开用例重新创建应用窗口。该源码提交的 Windows 包及团队主线验收待验证。 |
| 2026-11-28 | 基于 `353fb43` 的本轮本地工作区，Windows Java 21 | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' test`。从「新建 Paper」录入、验证保存失败、纠正后保存。在含空格的接收目录重新创建窗口并打开，检查搜索、图片和公式，再改名并从普通笔记往返。图谱复测缩放、拖拽、超限后恢复，以及连续布局、随即切换目录。另跑 Java 候选、外部 YAML 和模拟 HTTP 认证及限流。 | 32 项全部通过，0 失败、0 错误、0 跳过。图片搬迁在本机完成。真实 AI、目标机与团队主线待验证。 |
| 2026-11-28 | 本轮本地工作区，Windows Java 21，`DeepSeek-V4.1-Flash-1017` | 将预检输出上限从 160 调到 512，显式使用非流式响应，区分服务报文、模型 JSON 与输出截断。使用 `AIProbe --live` 发送内置公式样例，并复跑后台 JavaFX 和模拟 HTTP 全量测试。 | 真实请求退出码 0，解析到 51 字符的解释与 15 字符的 LaTeX，耗时 1745 ms。32 项回归全部通过。原格式错误的响应未保留，截断为排查推断。此记录对应接口预检，编辑器内 AI 功能按 V05 和 V11 验收。 |
| 2026-11-28 | V05 基于 `774ca12`，Windows Java 21，Mock 与本机模拟 HTTP | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' test`。从 AI 菜单走选区总结、取消晚到、超长输入、Paper 证据审核、修改后还原以及切走后返回，模拟外部改写后的保存冲突，再正常采纳。重开窗口并核对作者、正文、搜索、反链与图谱，随后手动核验来源。 | 35 项通过，0 失败、0 错误、0 跳过。本机源代码验收完成。 |
| 2026-11-28 | V05，Windows JavaFX，真实 `DeepSeek-V4.1-Flash-1017` | 从编辑器发送合成阅读材料，再从 Paper 粘贴合成摘要。样例给定分层采样、20 个样本和样本量较小的局限。分别从界面审核和选择保存。 | 总结保留了给定方法。Paper 保存了方法及局限和两条未核验来源，作者和 DOI 保持未知，重读 Markdown 后 UUID 和正文一致。另经任务服务测得示例总结 2179 ms、提取 4699 ms。团队主线与 Windows 发布包待复验。 |
| 2026-11-28 | CR-02，起始提交 `88ba2c2`，Windows Java 21、后台 JavaFX 与本机模拟 HTTP | 从空白页打开六个帮助主题，再从图谱、Reading、Paper 核对主题定位。检查零关联提示，重新保存链接后双击图谱节点，沿反链返回。从 Reading 选区和 Paper 粘贴材料切换预览，捕获实际发送的 Markdown，验证总结渲染并复跑 Paper 保存保护。 | 36 项通过，0 失败、0 错误、0 跳过。覆盖 T46–T48。构建 JAR 后核对六篇帮助资源与源文件的 SHA-256 一致。团队主线与 Windows 发布包待复验。 |
| 2026-11-28 | A02，起始提交 `3f1b1c8`，Windows Java 21，真实 `DeepSeek-V4.1-Flash-1017` 和后台 JavaFX | 使用三份合成材料复测英文、中文夹英文术语和矩阵分块公式。桌面回归从选区发起 Mock 请求，核对新提示词进入请求、总结中的公式渲染。 | 英文样例用英文总结并保留 `estimateRank` 与 0.8 ms。混排样例保留 `NCCL`、`ncclAllReduce` 与 `InfiniBand`。公式样例保留整除条件与 16 个子块，渲染器识别行内和独立公式。36 项回归全通过。 |
| 2026-11-28 | V09，起始提交 `88612ae`，本机 Windows Java 21、后台 JavaFX 和本机模拟 HTTP | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' package`。由桌面文件选择的后续入口导入同名图片，重开校验，取消导出后重试保存。删除原库图片后验证提示和已有 ZIP，再替换图片并导出。移走原库后，在中文和空格目录解压第一次导出的 ZIP，用新窗口复验两张图。另测 PNG、JPEG 字节、重复引用、引用式图片、BOM 与 CRLF、绝对和越界路径。 | 39 项全部通过，0 失败、0 错误、0 跳过。JAR 包含导出代码及哈希与源文件一致的帮助主题。本机完成 T39、T41 和 T40 的独立目录部分。另一台 Windows 断网打开及团队主线待验。 |
| 2026-11-28 | V10，起始提交 `18616d5`，本机 Windows Java 21、后台 JavaFX | 定向执行 `CodeCompletionTest` 与 `DesktopSmokeTest`。 | 四项候选测试通过，桌面用例在获取编辑器时提前失败。测试窗口刚打开笔记时尚未完成布局，修正测试的布局时机后复测。 |
| 2026-11-28 | V10，起始提交 `18616d5`，本机 Windows Java 21、后台 JavaFX 和本机模拟 HTTP | 离线 Maven 定向复测两类用例，再执行 `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' package`。使用键盘事件完成五语言候选、方向键选择、Tab、Esc、光标移动和切换笔记，检查未标记代码块中的配对、缩进、预览、磁盘及新窗口重开。复跑搜索、双链、图谱、Paper、AI 和图片分享。 | 定向 5 项通过，全量 41 项通过，0 失败、0 错误、0 跳过。JAR 包含补全入口和哈希一致的「快速上手」帮助。团队主线、Windows 发布包和目标机的断网操作待复验。 |
| 2026-11-28 | DEC-004、DEC-005，起始提交 `cfb4593`，本机 Windows Java 21、后台 JavaFX 与本机模拟 HTTP | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' package`。从设置添加、修改和删除词条，再从编辑器采纳、保存并重开。测试 JSON 导入预览、确认合并、重复项、错误项与并发写入。阅读版 ZIP 验证同名标题、原文保持及图片。在独立接收目录移走原库后，用 Pandoc 的 CommonMark 渲染验证标题、正文和两张本地图。 | 45 项全部通过，0 失败、0 错误、0 跳过。覆盖 T39–T43、T49 的本机验证。Windows 目标机断网、发布包和团队主线待验。 |
| 2026-11-28 | V11，起始提交 `0b5b17a`，本机 Windows Java 21、JavaFX、Mock、本机模拟 HTTP 及已配置的真实 API | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' '-Dlinknote.liveFormula=true' package`。从「AI → 补全当前公式」提交合成的行内分式和独立勾股公式，分别补齐 `^2` 和 `z^2`。核对源文和渲染、确认插入、手动保存并重开。Mock 覆盖编辑后撤回、光标移走再移回、切换笔记、晚到、取消、无效 LaTeX 和超时。模拟 HTTP 核对系统提示和发送材料各自所在的消息。 | 48 项通过，0 失败、0 错误、0 跳过。T44、T45 本机通过，JAR 包含公式任务及哈希一致的帮助。团队主线和正式 Windows 包待复验。 |
| 2026-11-28 | DEC-006，起始提交 `44a2697`，本机 JavaFX 与 Mock | 定向测试等待旧面板异步按钮时提前失败。修正等待条件后，就地测试在键入候选前缀后等待剩余候选超时。 | 核对输入焦点和光标位置，复测前缀匹配通过。沿用已验证的渲染显示剩余片段，在下轮全量回归验证。 |
| 2026-11-28 | DEC-006，起始提交 `44a2697`，本机 Windows Java 21、JavaFX、Mock、本机模拟 HTTP 与真实 API | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' '-Dlinknote.liveInlineFormula=true' package`。Mock 核对快捷键、默认关闭自动、发送范围、停顿合并、缓存、候选缩短、Esc 与光标移动、Tab 后手动保存。真实调用发送一条合成勾股材料，按附近文字补出 `c^2`，从界面采纳并回读 Markdown。 | 49 项通过，0 失败、0 错误、0 跳过。T50 本机通过，旧面板与本地代码补全一并复测。团队主线和正式 Windows 包待复验。 |
| 2026-11-29 | DEC-007，起始提交 `3a2ebb8`，本机 Windows Java 21、JavaFX、Mock 与模拟 HTTP | 首轮发现直接打开文件时的扫描范围扩大，图谱多载入了子目录。保留单层打开方式，将递归扫描放在「打开笔记库」入口。 | 原有单层流程与新增整库流程在全量复测中通过。本机模拟 HTTP 在具备回环访问的测试环境执行。 |
| 2026-11-29 | DEC-007，`codex/vault-management-recovery`，本机 Windows Java 21 | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' test`。检查空库、跨目录重命名、删除和恢复、UUID 与路径冲突、保存冲突两种处理、磁盘已写而索引失败，以及临时 Java 子进程中断后从界面恢复。 | 51 项通过，0 失败、0 错误、0 跳过。T12、T13、T15、T16 本机通过。AI 联动使用 Mock 和模拟 HTTP，团队版本与正式 Windows 包待验。 |
| 2026-11-29 | N01、DEC-002，起始提交 `7405c26`，本机 Windows Java 21 | `mvn -o '-Dlinknote.desktopSmoke=true' '-Dlinknote.apiLoopback=true' test`。桌面覆盖导入预检、取消、确认、搜索与图谱刷新、改名和重开。存储用例核对 Paper 与自定义字段、沿用固定 UUID、外部改动、目标占用和损坏 YAML。 | 56 项通过，0 失败、0 错误、0 跳过。团队版本待验。 |

早期的 20 项回归包括 `DesktopSmokeTest` 1 项、`LinkIndexTest` 1 项、`MarkdownPreviewTest` 3 项、`NoteSearchTest` 3 项、`NoteStorageTest` 5 项和 `NoteRenameServiceTest` 7 项。DEC-007 增加了进程退出后从应用入口恢复的联动测试。[JavaFX 测试](../src/test/java/linknote/DesktopSmokeTest.java) · [恢复测试](../src/test/java/linknote/storage/NoteRenameServiceTest.java)

后续记录可直接追加一行，写上提交、平台、用例编号、样例或命令、实际结果和证据位置。失败的记录保留，修复后的复测另记一行。
