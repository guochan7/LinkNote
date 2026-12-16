package linknote;

import javafx.application.Platform;
import javafx.scene.control.TextArea;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in desktop test. Input directory holds four private, UTF-8 test copies. */
class PreviewJourney {
    private WebView view;
    private TextArea editor;
    private Stage stage;

    private static <T> T fx(Callable<T> action) throws Exception {
        var job = new FutureTask<T>(action);
        Platform.runLater(job);
        return job.get(100,TimeUnit.SECONDS);
    }
    private Object js(String script) throws Exception {
        return fx(() -> view.getEngine().executeScript(script));
    }
    private void await(String condition) throws Exception {
        long end = System.nanoTime()+TimeUnit.SECONDS.toNanos(110);
        while (System.nanoTime()<end) {
            if (Boolean.TRUE.equals(js("!!(document.body && ("+condition+"))"))) return;
            Thread.sleep(90);
        }
        fail(condition);
    }
    private void capture(Path file) throws Exception {
        Thread.sleep(320);
        var pixels=fx(()->view.snapshot(null,null));
        int w=(int)pixels.getWidth(),h=(int)pixels.getHeight();
        var out=new java.awt.image.BufferedImage(w,h,java.awt.image.BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) out.setRGB(x,y,pixels.getPixelReader().getArgb(x,y));
        javax.imageio.ImageIO.write(out,"png",file.toFile());
    }

    private void verifyBoxEdges(Path input, String tag) throws Exception {
        js("Array.from(document.querySelectorAll('h3,h4')).find(e=>e.textContent.includes('2.5.1 密度')).scrollIntoView()");
        await("Array.from(document.querySelectorAll('.fbox')).some(e=>Math.abs(e.getBoundingClientRect().top)<120)");
        String heading = "Array.from(document.querySelectorAll('h3,h4')).find(e=>e.textContent.includes('2.5.1 密度')).getBoundingClientRect().top";
        for (var mode : java.util.List.of("preview-only", "dual", "editor-only", "dual")) {
            fx(() -> {
                stage.getScene().getRoot().lookupAll(".menu-button").stream()
                        .map(javafx.scene.control.MenuButton.class::cast).flatMap(m -> m.getItems().stream())
                        .filter(item -> mode.equals(item.getId())).findFirst().orElseThrow().fire();
                return null;
            });
            Thread.sleep(450);
            if (!mode.equals("editor-only")) assertEquals(0, ((Number) js(heading)).doubleValue(), 2, mode);
        }
        double width = fx(stage::getWidth);
        for (int step : new int[]{0,1,2,3,4,3,2,1,0}) {
            fx(() -> { stage.setWidth(width + step); return null; });
            Thread.sleep(180);
            js("Array.from(document.querySelectorAll('h3,h4')).find(e=>e.textContent.includes('2.5.1 密度')).scrollIntoView()");
            Thread.sleep(100);
            String bounds = (String) js("""
                    Array.from(document.querySelectorAll('.fbox'), e=>e.getBoundingClientRect())
                    .filter(r=>r.top>0 && r.bottom<innerHeight).slice(0,4)
                    .map(r=>[r.left,r.top,r.right,r.bottom].map(Math.round).join(',')).join(';')
                    """);
            var pixels = fx(() -> view.snapshot(null, null));
            String[] boxes = bounds.split(";");
            assertEquals(4, boxes.length, bounds);
            for (String box : boxes) {
                int[] b = java.util.Arrays.stream(box.split(",")).mapToInt(Integer::parseInt).toArray();
                for (int side = 0; side < 4; side++) {
                    boolean vertical = side % 2 == 0;
                    int start = vertical ? b[1] : b[0], end = vertical ? b[3] : b[2];
                    int gaps = 0;
                    for (int i = start + 2; i < end - 2; i++) {
                        boolean ink = false;
                        for (int d = -2; d <= 2; d++) {
                            int pos = b[side] + d;
                            var color = pixels.getPixelReader().getColor(vertical ? pos : i, vertical ? i : pos);
                            if (color.getBrightness() < .85) ink = true;
                        }
                        if (!ink) gaps++;
                    }
                    if (gaps > 1) {
                        capture(input.resolve(tag + "missing-edge.png"));
                        fail("width " + (width+step) + ", box " + box + ", side " + side + ", gaps " + gaps);
                    }
                }
            }
        }
        capture(input.resolve(tag + "density.png"));
    }

    @Test void realDocuments(@TempDir Path folder) throws Exception {
        var input=Path.of(System.getProperty("linknote.previewSamples","target/real_preview"));
        boolean baseline=Boolean.getBoolean("linknote.before");
        String tag=System.getProperty("tag","new08");
        Platform.startup(()->Platform.setImplicitExit(false));
        try {
            var app=fx(()->{
                var a=new LinkNoteApp();
                stage=new Stage();
                stage.setOpacity(0);
                a.start(stage);
                return a;
            });
            for (String name : java.util.List.of("java","LMTracer","Mycroft","math")) {
                Path copy=Files.copy(input.resolve(name+".md"),folder.resolve(name+".md"));
                Files.writeString(copy,"\n\nEND_"+name,StandardOpenOption.APPEND);
                long start=System.nanoTime();
                fx(()->{app.openFile(copy);stage.getScene().getRoot().applyCss();stage.getScene().getRoot().layout();view=(WebView)stage.getScene().lookup("#note-preview");
                    editor=(TextArea)stage.getScene().lookup("#note-editor");return null;});
                await("document.body.textContent.includes('END_"+name+"')");
                System.out.println(name+" loadMs="+(System.nanoTime()-start)/1000000+" metrics="+js("""
                    JSON.stringify([innerWidth,document.body.scrollWidth,document.body.scrollHeight,scrollY,
                     ...['h1,h2,h3','table','pre','a','.math-display','.math-inline','.katex','.math-error']
                     .map(sel=>document.querySelectorAll(sel).length)])
                    """));
                if (!baseline) {
                    assertEquals(0,((Number)js("scrollY")).intValue());
                    assertEquals(true,js("document.documentElement.scrollWidth<=innerWidth"));
                    if (name.equals("math")) {
                        System.out.println("unresolved="+js("JSON.stringify(Array.from(document.querySelectorAll('a[data-section]:not([data-resolved])'),a=>a.textContent))"));
                        assertEquals(614,((Number)js("document.querySelectorAll('.math-display').length")).intValue());
                        assertEquals(1358,((Number)js("document.querySelectorAll('.math-inline').length")).intValue());
                        assertEquals(72,((Number)js("document.querySelectorAll('a[data-resolved]').length")).intValue());
                        js("document.querySelectorAll('a[data-section]')[30].click()");
                        await("scrollY>3000 && document.querySelectorAll('.katex').length>5");
                        capture(input.resolve(tag+"chapter.png"));
                        js("Array.from(document.querySelectorAll('h2,h3,h4')).find(e=>e.textContent.includes('1.6 事件')).scrollIntoView();scrollBy(0,-170)");
                        capture(input.resolve(tag+"independence.png"));
                        js("scrollBy(0,380)");
                        capture(input.resolve(tag+"lower.png"));
                        verifyBoxEdges(input, tag);
                        js("window.scrollTo(0,0)");
                    }
                }
                capture(input.resolve(tag+name+".png"));
                if(name.equals("math") || name.equals("java")){
                    js("document.querySelector('table').scrollIntoView()");
                    capture(input.resolve(tag+name+"Table.png"));
                }
                js("scrollTo(0,Math.floor(document.body.scrollHeight*0.58))");
                Thread.sleep(350);
                int old=((Number)js("scrollY")).intValue();
                start=System.nanoTime();
                fx(()->{editor.appendText("\n\nUPDATED");return null;});
                await("document.body.textContent.includes('UPDATED')");
                Thread.sleep(250);
                int now=((Number)js("scrollY")).intValue();
                System.out.println(name+" updateMs="+(System.nanoTime()-start)/1000000+" scroll="+old+" -> "+now);
                if (!baseline) assertEquals(old,now,3);
                if (!baseline) {
                    js("window.anchor=Array.from(document.querySelectorAll('main>*')).find(el=>el.getBoundingClientRect().top>=0);window.at=anchor.getBoundingClientRect().top");
                    fx(()->{editor.insertText(0,"上方新增一段\n\n".repeat(8));return null;});
                    await("document.body.textContent.includes('上方新增')");
                    Thread.sleep(300);
                    assertEquals(true, js("anchor.isConnected && Math.abs(anchor.getBoundingClientRect().top-at)<3"));
                    fx(()->{for(int k=0;k<20;k++) editor.appendText("\n\n连续编辑"+k);return null;});
                    await("document.body.textContent.includes('连续编辑19')");
                    assertEquals(true, js("anchor.isConnected && Math.abs(anchor.getBoundingClientRect().top-at)<3"));
                    if (name.equals("math")) {
                        js("""
                            window.typeset=setInterval(()=>{
                                const list=Array.from(document.querySelectorAll('.pending')).slice(0,50);
                                if(!list.length)clearInterval(window.typeset);
                                for(const el of list){el.classList.remove('pending');renderLinkNoteMath(el);}
                            },40)
                            """);
                        await("!document.querySelector('.pending')");
                        System.out.println("KaTeX rendered="+js("document.querySelectorAll('.katex').length")
                                +" errors="+js("JSON.stringify(Array.from(document.querySelectorAll('.math-error'),e=>e.textContent.slice(0,48)).slice(0,6))"));
                        assertEquals(1972,((Number)js("document.querySelectorAll('.katex').length")).intValue());
                        assertEquals("[]", js("""
                            JSON.stringify(Array.from(document.querySelectorAll('.math-inline,.math-display')).filter(e=>{
                              let s=getComputedStyle(e), k=e.querySelector('.katex-html');
                              if(!k || k.getBoundingClientRect().height<1) return true;
                              if(e.classList.contains('math-inline')) return s.overflowX!=='visible' || s.overflowY!=='visible';
                              const r=e.getBoundingClientRect();
                              return Array.from(k.querySelectorAll('.base')).some(b=>{
                                let t=b.getBoundingClientRect();return t.top<r.top-1 || t.bottom>r.bottom+1;
                              });
                            }).map(e=>e.textContent.slice(0,14)).slice(0,8))
                            """));
                        System.out.println("inline overflow="+js("""
                          JSON.stringify(Array.from(document.querySelectorAll('.math-inline')).filter(e=>e.clientWidth>0 && (e.scrollWidth>e.clientWidth || e.scrollHeight>e.clientHeight)).map(e=>e.title||e.textContent.slice(0,16)))
                          """));
                        System.out.println("width="+js("document.documentElement.scrollWidth+' / '+innerWidth"));
                        assertEquals(true, js("document.documentElement.scrollWidth <= innerWidth"));
                    }
                }
                fx(()->{((javafx.scene.control.Button)stage.getScene().lookup("#save-button")).fire();return null;});
            }
        } finally { fx(()->{stage.hide();return null;});Platform.exit(); }
    }
}
