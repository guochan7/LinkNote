# LinkNote

LinkNote 是一个用 Java 21 和 JavaFX 21 开发的本地 Markdown 笔记工具。用「笔记库 → 打开笔记库」选择文件夹，左侧目录树可浏览子目录。直接打开一篇 `.md` 时，也可以在它所在的文件夹内编辑和导航。中间编辑 Markdown，右侧实时预览，下方可查看引用此笔记的来源。

## 启动

在 IntelliJ IDEA 打开项目根目录的 `pom.xml`，使用 JDK 21。同步 Maven 后，在右侧 Maven 面板运行「插件 → javafx → javafx:run」。若插件项没有展开，可在 Maven 面板使用「执行 Maven 目标」，输入 `javafx:run`。已安装 Maven 的终端也可在项目根目录运行 `mvn javafx:run`。

项目已有的 Maven 配置与依赖缓存位于项目目录。首次解析新依赖需要联网。公式使用随 Maven 依赖下载的 KaTeX 和字体。 [KaTeX 文档](https://katex.org/docs/api)

## 三分钟演示

1. 启动后从空白页点「打开示例」。打开《矩阵分块》，展示列表、Markdown 源文、表格和公式预览。
2. 点「新建笔记」，输入标题，例如「分块学习记录」。写入一段 Markdown 和一条 `[[缓存局部性]]`，按 `Ctrl+S` 保存。
3. 点预览里的「缓存局部性」，再点目标笔记下方「引用此笔记」里的「分块学习记录」，回到刚才的笔记。
4. 退出应用，重新启动后点「打开文件」，选中刚才保存的 `.md`。检查标题、正文及双链仍可用。

## 应用内帮助

编辑长笔记时，预览会保留正在阅读的段落。点击 Markdown 目录中的页内链接可跳到对应标题。较宽的表格、公式和代码块可在局部横向滚动。长篇数学笔记按阅读位置排版公式。

主窗口的「帮助」包含快速上手、双链与反链、图谱、重命名、AI 总结、智能整理、Paper 提取、图片分享和 AI 公式补全。图谱、AI 窗口和「图片与分享」菜单可直接打开相应主题。帮助随应用分发，可离线打开。

## 图片与单篇分享

在笔记正文中放好光标，点「图片与分享 → 插入图片」选择 PNG 或 JPEG。图片复制到笔记库的 `assets/`，正文插入相对路径，可在右侧预览。保存后点「图片与分享 → 导出单篇分享包」。ZIP 内是保留标题、正文和图片的阅读版。收件人完整解压后，用支持本地图片的 Markdown 编辑器预览 `note.md` 即可离线查看。

如遇缺图或路径错误，选中原来的 Markdown 图片语句，再用「插入图片」替换。导出失败时已有 ZIP 会保留。笔记原文件中的图片地址始终以保存的正文为准，分享包里的笔记副本使用包内路径。

## 本轮功能

- 「AI → 智能整理」按选区或全文并排展示原文与整理结果。可复制或确认保存。请检查事实和数字，保存会同时提交当前草稿。总结面板也支持确认追加到正文末尾。
- 在「设置 → AI 设置」导入 .env 或填写完整接口地址、模型 ID、API Key。测试连接仅发送固定文本。点击「保存并使用」后，四项 AI 功能共享本机 Windows 凭据，重启仍有效。
- Java 围栏可用 `sout` 和 `fori` 模板，输入前缀后按 Ctrl+Space 唤起候选，Tab 采纳。
- 将光标放进公式或选中单行表达式，按 Alt+/ 或点击「AI → 公式补全」。核对待发内容，按需勾选附近文字，生成后对照原式和预览。点击「确认替换」只更新草稿，按 Ctrl+S 保存。

## Windows 候选包

完整解压后，在可写目录双击 `LinkNote/LinkNote.exe`，保留包内运行时。示例笔记放在应用目录的 sample_vault 下。

构建时在项目根目录用 PowerShell 7 和 JDK 21 运行 `./scripts/package-windows.ps1 -Offline`。用 `-Maven` 指定 IDEA 内置 mvn.cmd，首次获取依赖时省略 `-Offline`。输出目录须为新目录，压缩包旁附构建信息。正式发布前再做跨机验证。

## 开发入口

开发范围、约束和阶段以 [V1.2 开发计划书](docs/linknote_v1_2_development_plan.md) 为准。开工及验收使用 [开发协作流程](docs/development_workflow.md) 和 [需求与验收对照表](docs/requirements_traceability.md)。已知问题、验证证据和待评审方案见 [缺陷与验证记录](docs/quality_register.md) 与 [设计决策记录](docs/design_decisions.md)。

## 本地代码补全

在 Markdown 围栏代码块内输入名称的开头，用上下方向键选择候选，按 Tab 插入，按 Esc 关闭。例如，在 C++ 代码块里输入 `std::co`，可以选中 `std::cout`。C、C++、Java、Python 和 JavaScript 使用各自的基础词表，代码块也会给出光标之前出现过的名称。补全可离线使用。

包括无标记的代码块在内，编辑时可自动配对括号和引号、跳过光标右侧已有的闭合符，按回车沿用当前行缩进。函数候选插入函数名，参数和导入按需填写。

在「设置 → 自定义补全」选择语言，即可增删或修改候选。点「从 JSON 导入」可批量合并，例如 `{"python":["np.linspace"],"cpp":["std::accumulate"]}`。确认前可以查看新增、重复和错误项。保存后当前编辑器立即使用新词表。

从源码启动时，用户词表位于项目的 `.linknote/completion_words.json`。Windows 应用包使用 `%LOCALAPPDATA%/LinkNote/completion_words.json`。本机词表在所有笔记间共用。

## 亲手验收

| 操作 | 预期 |
| --- | --- |
| 从空白页打开普通 UTF-8 `.md` | 没有 YAML 的笔记也能打开，默认标题取文件名 |
| 新建笔记并编辑正文 | 可预览标题、加粗、列表、代码、表格、`$...$` 行内公式和 `$$...$$` 独立公式。保存后修改状态消失 |
| 点「新建 Paper」，填写「论文信息」并保存 | 关闭再打开后，结构化字段和个人正文都在。留空的字段显示为「未知」。可以按标题或正文搜索定位 |
| 从两个目录导入同名图片，保存并导出分享包，将 ZIP 解压到另一个含中文或空格的目录 | 原笔记与包内笔记都能预览两张图。删除原库的一张图后再次导出，提示具体路径并保留已有 ZIP |
| 在 Python 代码块输入 `pri`，选中 `print` 后按 Tab，继续输入并保存重开 | 函数名补齐，光标后的正文保留。普通段落和行内代码继续按原方式编辑 |
| 从 A 保存 `[[B]]` 并点开，使用 B 的反链返回 | B 的反链列出 A。删除 A 的链接并保存后，B 的对应反链消失。代码中的双链保持普通文本 |
| 在左侧搜索「缓存」，再添加一个关键词 | 标题命中排在正文命中前，多个词都匹配才显示结果。列表展示文件名和正文片段，点击结果打开笔记。保存后立即更新 |
| 打开 B，点「重命名」，输入标题和文件名并查看影响 | 确认后保留 B 的 UUID，将当前目录中已解析的引用改为新路径，例如 `[[./new-name]]`。重开后仍可以往返跳转，反链与图谱指向改名后的笔记 |
| 编辑后尝试切换笔记或关闭应用 | 可选「保存」「放弃修改」「继续编辑」。保存失败时草稿仍留在编辑区 |
| 应用打开时，用其他编辑器修改当前文件，再从 LinkNote 保存 | 出现磁盘修改提示，磁盘外部改动和编辑区草稿都保留 |
| 完全退出再启动，并手动打开上次保存的文件 | 可读到已保存的标题和正文，依靠磁盘中的 Markdown 重新构建反链 |

重命名备份和操作记录保存在笔记目录的 `.linknote/rename_operations/`。重命名中断后，再次打开该目录中的笔记会提示恢复。遇到外部改动冲突时，按提示查看相应的原文件和备份。

## 答辩时的关键断点

| 从哪里进入 | 跟读顺序 | 要能讲清的状态 |
| --- | --- | --- |
| 打开文件 | `LinkNoteApp.openFile` → `MarkdownNoteRepository.scanFolder` → `showFolder` | `Note` 是磁盘快照，JavaFX 控件保存编辑草稿。普通 Markdown 可用文件名作为标题 |
| 保存 | `LinkNoteApp.saveCurrentNote` → `MarkdownNoteRepository.save` → `replaceListedNote` | 写入临时文件并核对原文件指纹，成功替换后才刷新已保存状态和反链 |
| 双链与反链 | `MarkdownPreview` → `LinkNoteApp.followLink` → `NoteCatalog.resolve` → `openNote`，反链按钮直接打开 `LinkIndex` 给出的来源笔记 | 预览与反链共用相同的 Markdown 解析规则。前向跳转解析当前链接，反链从已保存的正文计算 |
| 搜索 | `LinkNoteApp.refreshNoteList` → `NoteSearch.find` | 查当前目录的保存快照，依次按标题匹配词数、正文匹配词数和文件路径排列 |
| 重命名 | `LinkNoteApp.chooseRename` → `NoteRenameService.prepare` / `commit` → `RenameJournal` | 先从已保存的正文生成影响清单，再备份并逐文件校验指纹。提交成功后从磁盘重建关系 |

## 测试

- 离线组件计时可执行 `mvn -o '-Dtest=VaultTiming' test`。临时生成 100 篇约 20 KB 笔记，进行三轮整库加载、关键词查找、保存重建与布局。
- 完整本机回归开启 `linknote.desktopSmoke` 和 `linknote.apiLoopback`。若要额外验证真实 AI，显式传入 `'-Dlinknote.liveRevision=true'`、`'-Dlinknote.liveFormula=true'`。这些开关使用合成材料并消耗配置服务的额度。

运行 `mvn test` 验证文件读写、冲突保护、链接索引和多语言候选等规则。Windows 上运行 `mvn '-Dlinknote.desktopSmoke=true' test` 复跑实际界面的新建、保存、搜索、重命名、代码补全和重开。加 `'-Dlinknote.apiLoopback=true'` 可用本机模拟 HTTP 服务复验 Chat Completions。

### AI 总结与论文提取

- 打开笔记并选中一段正文，选择工具栏「AI → 总结当前材料」。无选区时处理当前正文。用「预览」或「Markdown 原文」核对本次发送的材料，确认后可取消请求或复制 Markdown 总结。
- 打开 Paper，选择「AI → 提取论文信息」，粘贴材料，选择范围和字段，切到「预览」核对。返回后对照原值与原文证据，勾选需要保存的字段。可另选是否把材料追加到正文。标题建议通过「重命名」采用。
- 论文提取的来源初始为未核验，保存后可通过「AI → 查看与核验来源」检查。已有草稿发生变化时，重新打开 AI 窗口处理新版本。
- 已保存的配置优先，其次使用完整的一组环境变量。可在「AI 设置 → 开发调试」临时启用离线模拟。

### AI 公式补全

将光标放进公式或选中单行表达式，按 Alt+/ 或点击「AI → 公式补全」。核对待发内容，按需勾选附近文字，生成后对照原式和预览。点击「确认替换」只更新草稿，按 Ctrl+S 保存。

可尝试输入 $ S = 1/2 ab $。更换接口地址后须重新填写密钥。不要将个人 .env 放入分享包。

### AI 接口预检

在 IDEA 运行 `linknote.ai.AIProbe`，程序参数使用 `--mock` 可本地验证。真实请求使用 `--live`，从运行环境读取 `LINKNOTE_AI_ENDPOINT`（完整的 Chat Completions URL）、`LINKNOTE_AI_MODEL` 与 `LINKNOTE_AI_KEY`。预检只发送内置的短公式样例，输出模式、响应长度和耗时。Key 随运行环境提供。

中期范围限于本地笔记和链接，单文件最多 2 MiB。普通 Markdown 仅改正文时保留无 YAML 的文件形式，首次改标题时将标题与 UUID 写入 YAML。正式阶段仍参照 [V1.2 开发计划书](docs/linknote_v1_2_development_plan.md)。
