package linknote.ui;

import linknote.ai.*;
import linknote.links.*;
import linknote.model.PaperField;
import linknote.search.NoteSearch;
import linknote.storage.MarkdownNoteRepository;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/** Cartesian test pairs cover independent Markdown contexts and boundary conditions. */
class ScenarioMatrixTest {
    @TempDir Path temp;
    private final MarkdownPreview md = new MarkdownPreview();

    @TestFactory List<DynamicTest> matrix() {
        var cases = new ArrayList<DynamicTest>();
        for (String url : List.of("https://example.invalid/v1/chat/completions","http://127.0.0.1:9999/chat/completions",
                "http://remote.invalid/chat/completions","https://user@example.invalid/chat/completions","https://example.invalid/v1")) {
            for (int timeout : List.of(5,120,121)) cases.add(dynamicTest("config "+url+" "+timeout, () -> {
                var config = new AIProfile.Config(url,"course","fake",timeout);
                if (timeout<=120 && (url.startsWith("https://example.invalid/v1/") || url.contains("127.0.0.1"))) {
                    try (var client = config.connect()) { assertNotNull(client); }
                } else assertThrows(IllegalArgumentException.class,config::connect);
            }));
        }
        for (String raw : List.of("$ S = 1/2 ab $","$$x+y$$","$E_k =", "$$\n\\frac{a}{b}\n$$","$lim x->0 sinx/x$")) {
            for (String before : List.of("","前文。","📐\n\n","~~~java\nint x;\n~~~\n\n","# 章节\n\n")) {
                cases.add(dynamicTest("range "+before+raw, () -> {
                    String doc=before+raw+"\n\n[[参考文献]]";
                    var target=md.mathTarget(doc,before.length()+2,before.length()+2).orElseThrow();
                    assertEquals(raw,doc.substring(target.from(),target.to()));
                    assertEquals(raw.startsWith("$$")?"$$x=1$$":"$x=1$",target.wrapped("x=1"));
                }));
            }
        }
        for (String token : List.of("$ E = mc^2 $","[[目标]]","![图](assets/1.png)","~~~java\nint a;\n~~~","[说明](doc.md)")) {
            for (String change : List.of("move","drop","duplicate","edit")) cases.add(dynamicTest("writing "+change+token,()->{
                String original = "原句\n\n"+token;
                String proposed = switch(change) {
                    case "move" -> token+"\n\n## 整理\n\n原句";
                    case "drop" -> "原句";
                    case "duplicate" -> original+"\n\n"+token;
                    default -> original.replace("mc","nc").replace("目标","新名").replace("1.png","2.png")
                            .replace("int a","int b").replace("doc.md","a.md");
                };
                assertEquals(change.equals("move"),md.preservesMarkup(original,new WritingTask(original).parse(proposed)));
            }));
        }
        for (String content : List.of("采用分层采样。","Methods: sampling.","公式 $x^2$。","📐 报告 42%","双链 [[采样]]")) {
            for (String mode : List.of("summary","quoted","missing","fabricated")) cases.add(dynamicTest(mode+content,()->{
                if (mode.equals("summary")) {
                    var task = new ReadingTask(content);
                    assertTrue(task.prompt().contains(content));
                    assertEquals(content,task.parse("  "+content+"\n"));
                    return;
                }
                var task=new PaperTask(content,PaperTask.Scope.EXCERPT,List.of(PaperField.METHOD));
                String answer=mode.equals("missing") ? "{\"fields\":{}}" :
                        "{\"fields\":{\"method\":{\"value\":\"结果\",\"evidence\":\""
                                +(mode.equals("quoted")?content:"没有的依据")+"\"}}}";
                assertEquals(mode.equals("quoted"),task.parse(answer).getFirst().known());
            }));
        }
        for (var pair : Map.of("**加粗**","<strong>","*斜体*","<em>","[文档](https://example.com)","文档",
                "\u0060abc\u0060","<code>","[[关联]]","data-linknote-target").entrySet()) {
            for (var prefix : List.of("## ","> ","1. ","- ","正文📚 ")) cases.add(dynamicTest("render "+prefix+pair.getKey(),()->
                    {
                        var html = md.render(prefix+pair.getKey());
                        assertTrue(html.contains(pair.getValue()), pair.getKey());
                        if (pair.getValue().equals("文档")) assertFalse(html.contains("href=\"https://example.com"));
                    }));
        }
        for (var item : Map.of("c","strl","cpp","std::co","java","System.o","python","pri","js","console.lo").entrySet()) {
            for (String style : List.of("active","comment","string","draft")) cases.add(dynamicTest("code "+item.getKey()+style,()->{
                String prefix="~~~"+item.getKey()+"\n"+switch(style) {
                    case "comment" -> item.getKey().equals("python")?"# ":"// ";
                    case "string" -> "\"";
                    default -> "    ";
                }+item.getValue();
                var list=new CodeCompletion(CompletionWords::defaultWords).suggest(
                        prefix+(style.equals("draft")?"":"\n~~~"),prefix.length());
                assertEquals(style.equals("active")||style.equals("draft"),!list.isEmpty());
            }));
        }
        for (String body : List.of("纯文本","## 标题\n\n$ S = 1/2 ab $","中文📚 *English*","~~~c\nint main(){}\n~~~","[[目标]]")) {
            for (String operation : List.of("paper","note","external","scan","secondSave")) cases.add(dynamicTest("file "+operation+body,()->{
                var repo=new MarkdownNoteRepository(Files.createTempDirectory(temp,"repo"));
                var note=operation.equals("paper")?repo.createPaper("example"):repo.create("example");
                var saved=repo.save(note,note.title(),body);
                if (operation.equals("external")) {
                    Files.writeString(saved.path(),"\nexternal",StandardOpenOption.APPEND);
                    assertThrows(IOException.class,()->repo.save(saved,saved.title(),"conflict"));
                    assertTrue(Files.readString(saved.path()).endsWith("external"));
                } else {
                    if (operation.equals("secondSave")) repo.save(saved,saved.title(),body+"!");
                    var copy=operation.equals("scan")?repo.scanWorkspace().notes().getFirst():repo.read(note.path());
                    assertEquals(note.id(),copy.id());
                    assertEquals(note.isPaper(),copy.isPaper());
                    assertEquals(body+(operation.equals("secondSave")?"!":""),copy.body());
                }
            }));
        }
        for (String target : List.of("English","中文","混合 QA","2026","Greek-α")) {
            for (String form : List.of("normal","quote","code","duplicate","heading")) cases.add(dynamicTest("graph "+target+form,()->{
                var repo=new MarkdownNoteRepository(Files.createTempDirectory(temp,"index"));
                var a=repo.create("source");
                var b=repo.create(target);
                String ref="[["+target+"]]";
                String text=switch(form) {
                    case "quote" -> "> "+ref;
                    case "code" -> "\u0060"+ref+"\u0060";
                    case "duplicate" -> ref+" 和 "+ref;
                    case "heading" -> "## "+ref;
                    default -> ref;
                };
                var list=List.of(repo.save(a,a.title(),text),b);
                var index=new LinkIndex(new NoteCatalog(repo.root(),list),list,md::wikiReferences);
                assertEquals(form.equals("code")?0:1,index.backlinks(b).size());
                assertEquals(form.equals("code")?0:1,index.edges().size());
                assertEquals(2,NoteSearch.find(list,target).size());
            }));
        }
        for (String url : List.of("assets/a.png","folder/a%20b.png","./photo.jpg","img/中文.png","x/y/z.jpeg")) {
            for (String form : List.of("inline","quote","code","reference")) cases.add(dynamicTest("image "+form+url,()->{
                String pic="![图]("+url+")";
                var refs=md.imageReferences(switch(form) {
                    case "code" -> "~~~md\n"+pic+"\n~~~";
                    case "quote" -> "> "+pic;
                    case "reference" -> "![图][x]\n\n[x]: "+url;
                    default -> pic;
                });
                if (form.equals("code")) assertTrue(refs.isEmpty());
                else {
                    assertEquals(1,refs.size());
                    assertEquals(url,refs.getFirst().destination());
                    assertTrue(refs.getFirst().withDestination("assets/image.png").contains("assets/image.png"));
                }
            }));
        }
        for (String raw : List.of("x=","S=1/2 ab","\\frac{a}{b}","E_k=")) {
            for (String invalid : List.of("{}","[]","not json","{\"status\":\"ok\",\"formula\":\"$x$\"}",
                    "{\"status\":\"ok\",\"insert\":\"x\"}")) cases.add(dynamicTest("protocol "+raw+invalid,()->
                    assertThrows(IllegalStateException.class,()->new CompletionTask(raw,"",false).parse(invalid))));
        }
        assertEquals(215,cases.size());
        return cases;
    }
}
