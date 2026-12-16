package linknote;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import linknote.ui.LivePreview;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit local run with a private SHA-256 manifest. */
class CorpusJourney {
    private WebView web;
    private LivePreview preview;
    private <T> T fx(Callable<T> action) throws Exception {
        var job = new FutureTask<>(action);
        Platform.runLater(job);
        return job.get(90,TimeUnit.SECONDS);
    }

    @Test void corpus() throws Exception {
        Path base = Path.of(System.getProperty("linknote.corpus", "target/cr07"));
        Platform.startup(() -> Platform.setImplicitExit(false));
        var stage = fx(() -> {
            web = new WebView();
            preview = new LivePreview(web.getEngine(), s -> {});
            Stage s = new Stage();
            s.setOpacity(0);
            s.setScene(new Scene(web,520,600));
            s.show();
            return s;
        });
        try(var report=Files.newBufferedWriter(base.resolve(System.getProperty("tag","after")+".tsv"))) {
            for(String line:Files.readAllLines(base.resolve("manifest.tsv"))) {
                String[] row=line.split("\t",2);
                Path file=Path.of(row[1]);
                assertEquals(row[0],HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
                String marker="END"+row[0];
                String source=Files.readString(file)+"\n\n"+marker;
                long start=System.nanoTime();
                fx(()->{preview.show(source,base.resolve("copies").toAbsolutePath(),file.toAbsolutePath());return null;});
                String result=null;
                while(result==null && System.nanoTime()-start<TimeUnit.SECONDS.toNanos(25)){
                    Thread.sleep(60);
                    result=fx(()->(String)web.getEngine().executeScript("""
                        (function(){
                          if(!document.body || !document.body.textContent.includes('%s')) return null;
                          let pending=[...document.querySelectorAll('.pending')];
                          if(pending.length){
                            for(let el of pending){el.classList.remove('pending');renderLinkNoteMath(el);}
                            return null;
                          }
                          let all=s=>Array.from(document.querySelectorAll(s));
                          if(all('img').some(i=>!i.complete))return null;
                          window.risks=all('p,li,td,h1,h2,h3').filter(e=>e.scrollWidth>e.clientWidth+1);
                          return JSON.stringify([document.documentElement.scrollWidth-innerWidth,
                            all('.math-inline').filter(e=>getComputedStyle(e).overflowX!=='visible' && e.scrollWidth>e.clientWidth).length,
                            all('.math-error').map(e=>e.textContent.slice(0,60)),all('img').filter(i=>!i.naturalWidth).length,
                            window.risks.map(e=>[e.tagName,e.scrollWidth-e.clientWidth,e.textContent.slice(0,30)]),
                            all('.math-inline .base').filter(e=>{
                              const r=e.getBoundingClientRect();
                              return !e.closest('table,pre') && (r.left<0 || r.right>innerWidth+1);
                            }).map(e=>e.textContent.slice(0,40))]);
                        })()
                        """.formatted(marker)));
                }
                report.write(line+"\t"+(System.nanoTime()-start)/1000000+"\t"+result+"\n");
                report.flush();
                assertNotNull(result, "Preview did not load: "+file);
                int count = fx(() -> ((Number)web.getEngine().executeScript("risks.length")).intValue());
                for (int i=0; i<count; i++) {
                    int index=i;
                    fx(()->web.getEngine().executeScript("risks["+index+"].scrollIntoView();scrollBy(0,-30)"));
                    Thread.sleep(110);
                    var shot=fx(()->web.snapshot(null,null));
                    var target=base.resolve("risks");
                    Files.createDirectories(target);
                    var out=new java.awt.image.BufferedImage(520,600,java.awt.image.BufferedImage.TYPE_INT_RGB);
                    for(int y=0;y<600;y++) for(int x=0;x<520;x++) out.setRGB(x,y,shot.getPixelReader().getArgb(x,y));
                    javax.imageio.ImageIO.write(out,"png",target.resolve(row[0]+"-"+i+".png").toFile());
                    assertTrue(fx(()->(Boolean)web.getEngine().executeScript("""
                        (()=>{
                          const e=risks[%d],r=e.getBoundingClientRect();
                          return r.right+e.scrollWidth-e.clientWidth<=innerWidth && getComputedStyle(e).overflowX==='visible';
                        })()
                        """.formatted(index))),file.toString());
                }
            }
        } finally {fx(()->{preview.close();stage.hide();return null;});Platform.exit();}
    }
}
