package linknote.ui;

import linknote.links.LinkIndex;
import linknote.links.NoteCatalog;
import linknote.model.Note;
import linknote.search.NoteSearch;
import linknote.storage.MarkdownNoteRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CourseVaultTest {
    @Test void mixedCourses(@TempDir Path temp) throws Exception {
        Path folder = System.getProperty("linknote.qaVault") == null ? temp :
                Files.createDirectory(Path.of(System.getProperty("linknote.qaVault")));
        var repo = new MarkdownNoteRepository(folder);
        String[] courses = {"高等数学","大学物理","算法","Java","离散数学","计算机组成","Paper","实验报告","其他"};
        int[] counts = {30,25,30,20,20,20,15,15,25};
        String[] topics = {"积分 $\\int_0^1 x^2 dx$","动能 $ E_k = mv^2/2 $","二分查找 $O(\\log n)$",
                "~~~java\nSystem.out.println(42);\n~~~","逻辑 $P\\Rightarrow Q$","Cache 与总线",
                "Synthetic methods and limitations.","测量与误差 $\\Delta x$","复习安排"};
        var names = new ArrayList<String>();
        for (int k=0;k<counts.length;k++) for (int n=1;n<=counts[k];n++) names.add("course-"+k+"-"+n);
        Files.createDirectories(folder.resolve("assets"));
        Files.write(folder.resolve("assets/point.png"), Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="));
        int i=0;
        for (int k=0;k<counts.length;k++) for (int n=1;n<=counts[k];n++,i++) {
            String title = names.get(i);
            var note = k==6 ? repo.createPaper(title) : repo.create(title);
            var text = "## "+title+"\n\n"+topics[k]+"\n\n|序号|值|\n|---|---|\n|"+i+"|"+n+"|\n\n"
                    + "中英文测试 sample ".repeat(1+i%35)+"\n\n![图](assets/point.png)\n\n"
                    + "[["+names.get((i+1)%200)+"]] [["+names.get((i+65)%200)+"]]\n\nQA-"+(1000+i);
            assertTrue(Files.isRegularFile(note.path().resolveSibling("assets/point.png")));
            repo.save(note,title,text);
        }
        var opened = new MarkdownNoteRepository(folder);
        var scan = opened.scanWorkspace();
        assertTrue(scan.problems().isEmpty(), scan.problems().toString());
        var notes = scan.notes();
        assertEquals(200,notes.size());
        assertEquals(15,notes.stream().filter(Note::isPaper).count());
        var markdown = new MarkdownPreview();
        var graph = new LinkIndex(new NoteCatalog(opened.root(),notes),notes,markdown::wikiReferences);
        assertEquals(400,graph.edges().size());
        for (int n=0;n<200;n++) assertEquals(names.get(n),NoteSearch.find(notes,"QA-"+(1000+n)).getFirst().note().title());
        var ids = notes.stream().map(Note::id).toList();
        assertEquals(200,GraphLayout.calculate(ids,Set.copyOf(graph.edges()),GraphLayout.Bounds.forCount(200)).size());
    }
}
