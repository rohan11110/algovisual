package com.dsaviz.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.RunResult;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The worker never serves a sandbox result it cannot validate, and never echoes bad content. */
class ResultValidatorTest {

    private final ResultValidator v = new ResultValidator(1024 * 1024);

    private RunResult check(String json) {
        return v.validate(new Sandbox.Output(json.getBytes(StandardCharsets.UTF_8), "", 0, false, 1));
    }

    private static String result(String status, String events) {
        return """
                {"version":3,"status":"%s","truncated":false,"limit":null,"exitCode":0,"stdout":"","stderr":"",
                 "compileErrors":[],"error":null,"events":%s,"warnings":[],"timing":{"compileMs":1,"runMs":1}}
                """.formatted(status, events);
    }

    @Test
    void acceptsAWellFormedResult() {
        RunResult r = check(result("completed", """
                [{"seq":1,"type":"call","frame":"f1","method":"Main.main","depth":1},
                 {"seq":2,"type":"line","frame":"f1","line":3},
                 {"seq":3,"type":"new","id":"o1","kind":"array","class":"int[]","length":2,"values":[0,{"long":"5"}]},
                 {"seq":4,"type":"local","frame":"f1","name":"a","value":{"ref":"o1"}},
                 {"seq":5,"type":"return","frame":"f1","value":null}]
                """));
        assertEquals("completed", r.status());
        assertEquals(5, r.events().size());
    }

    @Test
    void rejectsNonJsonWithoutEchoingIt() {
        RunResult r = check("<script>alert(1)</script>");
        assertEquals("internal_error", r.status());
        assertFalse(r.error().message().contains("script"));
    }

    @Test
    void rejectsUnknownEventTypes() {
        assertEquals("internal_error", check(result("completed", "[{\"seq\":1,\"type\":\"pwn\"}]")).status());
    }

    @Test
    void rejectsSeqGoingBackwards() {
        RunResult r = check(result("completed", """
                [{"seq":2,"type":"line","frame":"f1","line":3},{"seq":1,"type":"line","frame":"f1","line":4}]
                """));
        assertEquals("internal_error", r.status());
    }

    @Test
    void rejectsMalformedReferencesAndValues() {
        assertEquals("internal_error", check(result("completed",
                "[{\"seq\":1,\"type\":\"local\",\"frame\":\"f1\",\"name\":\"x\",\"value\":{\"ref\":\"../etc\"}}]")).status());
        assertEquals("internal_error", check(result("completed",
                "[{\"seq\":1,\"type\":\"local\",\"frame\":\"f1\",\"name\":\"x\",\"value\":{\"long\":\"12abc\"}}]")).status());
        assertEquals("internal_error", check(result("completed",
                "[{\"seq\":1,\"type\":\"local\",\"frame\":\"x\",\"name\":\"x\",\"value\":1}]")).status());
    }

    @Test
    void checksOperationsAndReads() {
        String op = "[{\"seq\":1,\"type\":\"op\",\"id\":\"o1\",\"method\":\"push\",\"args\":[%s],\"result\":null}]";
        assertEquals("completed", check(result("completed", op.formatted("1"))).status());
        assertEquals("internal_error", check(result("completed", op.formatted("{\"ref\":\"x\"}"))).status());
        String reads = "[{\"seq\":1,\"type\":\"reads\",\"cells\":[%s]}]";
        assertEquals("completed", check(result("completed", reads.formatted("[\"o1\",0]"))).status());
        assertEquals("internal_error", check(result("completed", reads.formatted("[\"o1\",-1]"))).status());
        assertEquals("internal_error", check(result("completed", reads.formatted("[0,\"o1\"]"))).status());
    }

    @Test
    void checksTheAnalysisOfTheSource() {
        String ok = """
                {"types":[],"methods":[],"loops":[],"branches":[],"variables":[{"scope":"Main.f","name":"x","type":"int[]",
                 "shape":"array","line":3,"indexes":[["i"]],"facts":[{"kind":"swap","line":4,"text":"x[i] = x[j]","vars":[]}]}]}
                """;
        String with = result("completed", "[]").replace("\"warnings\":[]", "\"warnings\":[],\"analysis\":" + ok);
        RunResult r = check(with);
        assertEquals("completed", r.status());
        assertEquals("x", r.analysis().variables().get(0).name());
        assertEquals("internal_error", check(with.replace("\"shape\":\"array\"", "\"shape\":\"evil\"")).status());
        assertEquals("internal_error", check(with.replace("\"kind\":\"swap\"", "\"kind\":\"evil\"")).status());
        assertEquals("internal_error", check(with.replace("x[i] = x[j]", "x".repeat(500))).status());
    }

    @Test
    void checksCounts() {
        String with = result("completed", "[]").replace("\"warnings\":[]", "\"warnings\":[],\"counts\":[{\"line\":7,\"steps\":5000000000}]");
        assertEquals(new RunResult.LineCount(7, 5_000_000_000L), check(with).counts().getFirst());
        assertEquals("internal_error", check(with.replace("5000000000", "-1")).status());
        assertEquals("internal_error", check(with.replace("\"line\":7", "\"line\":\"x\"")).status());
        assertEquals("internal_error", check(with.replace("{\"line\":7,\"steps\":5000000000}", "null")).status());
    }

    @Test
    void rejectsNonFinalStatusAndUnknownVersion() {
        assertEquals("internal_error", check(result("running", "[]")).status());
        assertEquals("internal_error", check(result("completed", "[]").replace("\"version\":3", "\"version\":9")).status());
    }

    @Test
    void timeoutAndEmptyOutputBecomeClearStatuses() {
        assertEquals("timeout", v.validate(new Sandbox.Output(new byte[0], "", -1, true, 1)).status());
        RunResult empty = v.validate(new Sandbox.Output(new byte[0], "", 137, false, 1));
        assertEquals("internal_error", empty.status());
        assertTrue(empty.error().message().contains("137"));
    }

    @Test
    void rejectsOversizedResults() {
        ResultValidator small = new ResultValidator(100);
        String big = result("completed", "[]");
        assertEquals("internal_error",
                small.validate(new Sandbox.Output(big.getBytes(StandardCharsets.UTF_8), "", 0, false, 1)).status());
    }
}
