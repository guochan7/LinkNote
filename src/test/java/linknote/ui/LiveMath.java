package linknote.ui;

import linknote.ai.CompletionTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class LiveMath {
    @Test @EnabledIfSystemProperty(named="linknote.livePaper", matches="true")
    void paperEvidence() throws Exception {
        var task = new linknote.ai.PaperTask("本研究采用分层采样。研究局限是样本量小。",
                linknote.ai.PaperTask.Scope.ABSTRACT, java.util.List.of(
                linknote.model.PaperField.METHOD, linknote.model.PaperField.LIMITATIONS));
        try (var client = AIProfile.Config.read(Path.of(".env")).connect()) {
            int passed = 0;
            for (int i=0; i<3; i++) {
                String answer = client.complete(task.prompt(),task.maxTokens()).get(35,TimeUnit.SECONDS);
                var result = task.parse(answer);
                if (result.stream().anyMatch(s -> !s.known())) {
                    var fields = new com.fasterxml.jackson.databind.json.JsonMapper().readTree(
                            answer.replace("\u0060\u0060\u0060json","").replace("\u0060\u0060\u0060","")).path("fields");
                    System.out.println("Paper response shape " + fields.getNodeType() + " / " + fields.size());
                    for (String key : java.util.List.of("method","limitations")) {
                        var item=fields.path(key);
                        String quote=item.path("evidence").asText();
                        System.out.println(key+" "+item.getNodeType()+" "+item.path("value").getNodeType()
                                +" evidence "+item.path("evidence").getNodeType()+" "+quote.length()
                                +" exact="+task.material().contains(quote));
                    }
                }
                if (result.stream().allMatch(linknote.ai.PaperTask.Suggestion::known)) passed++;
            }
            assertEquals(3,passed);
        }
    }

    @Test @EnabledIfSystemProperty(named="linknote.liveMath", matches="true")
    void syntheticOnly() throws Exception {
        var cases = Files.readAllLines(Path.of("docs/qa/math_cases.tsv"));
        assertEquals(60, cases.size());
        var out = Path.of("target/math-"+System.currentTimeMillis()+".tsv");
        int failures = 0;
        int consecutive = 0;
        try (var client = AIProfile.Config.read(Path.of(".env")).connect()) {
            int id = 0;
            for (var row : cases) {
                ++id;
                if (Integer.getInteger("linknote.mathCase", id) != id) continue;
                var parts = row.split("\t");
                var task = new CompletionTask(parts[0],parts[1],false);
                String text;
                try {
                    var result = task.parse(client.complete(task.instructions(),task.prompt(),task.maxTokens())
                            .get(35, TimeUnit.SECONDS));
                    text = result.hasSuggestion() ? result.formula() : "?";
                    consecutive = 0;
                } catch (Exception failure) {
                    text = "ERROR " + failure.getClass().getSimpleName();
                    failures++;
                    consecutive++;
                }
                Files.writeString(out, id+"\t"+parts[2]+"\t"+text+"\n", StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                assertTrue(consecutive < 3, "连续失败，停止调用");
            }
        }
        assertEquals(0,failures);
    }
}
