package io.mateu.baton.claudecode.run;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StreamJsonEventsTest {

    @Test
    void reads_the_init_the_text_and_tool_calls_and_the_result() {
        assertThat(StreamJsonEvents.parse("""
                {"type":"system","subtype":"init","session_id":"abc","model":"claude-opus","tools":["Bash"]}"""))
                .containsExactly(new TurnEvent.Started("abc", "claude-opus"));

        assertThat(StreamJsonEvents.parse("""
                {"type":"assistant","message":{"content":[{"type":"text","text":"Looking."},\
                {"type":"tool_use","id":"t1","name":"Edit","input":{"file_path":"src/Foo.java","old_string":"a"}},\
                {"type":"tool_use","id":"t2","name":"Bash","input":{"command":"mvn  -q\\n test"}}]}}"""))
                .containsExactly(new TurnEvent.Text("Looking."),
                        new TurnEvent.Tool("Edit", "Editing src/Foo.java"),
                        new TurnEvent.Tool("Bash", "Running mvn -q test"));

        var result = (TurnEvent.Result) StreamJsonEvents.parse("""
                {"type":"result","subtype":"success","is_error":false,"duration_ms":1200,"num_turns":3,\
                "result":"Done.","session_id":"abc","total_cost_usd":0.12,\
                "usage":{"input_tokens":100,"output_tokens":20,"cache_read_input_tokens":5000,"cache_creation_input_tokens":7}}""")
                .getFirst();
        assertThat(result.text()).isEqualTo("Done.");
        assertThat(result.error()).isFalse();
        assertThat(result.numTurns()).isEqualTo(3);
        assertThat(result.costUsd()).isEqualTo(0.12);
        assertThat(result.usage()).isEqualTo(new TurnEvent.Usage(100, 20, 5000, 7));
    }

    @Test
    void a_result_that_is_not_a_success_is_an_error_that_says_why() {
        var result = (TurnEvent.Result) StreamJsonEvents.parse("""
                {"type":"result","subtype":"error_max_turns","is_error":true,"session_id":"abc"}""").getFirst();
        assertThat(result.error()).isTrue();
        assertThat(result.text()).contains("error_max_turns");
    }

    @Test
    void ignores_what_it_does_not_know() {
        assertThat(StreamJsonEvents.parse("not json")).isEmpty();
        assertThat(StreamJsonEvents.parse("{\"type\":\"user\",\"message\":{}}")).isEmpty();
        assertThat(StreamJsonEvents.parse("{\"type\":\"stream_event\"}")).isEmpty();
        assertThat(StreamJsonEvents.parse("")).isEmpty();
    }

    @Test
    void long_summaries_are_cut() {
        var line = "{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"tool_use\",\"name\":\"Bash\","
                + "\"input\":{\"command\":\"" + "x".repeat(500) + "\"}}]}}";
        var tool = (TurnEvent.Tool) StreamJsonEvents.parse(line).getFirst();
        assertThat(tool.summary()).hasSize(160).endsWith("…");
    }

    @Test
    void the_tools_that_say_how_the_work_goes_are_also_signals() {
        assertThat(StreamJsonEvents.parse("""
                {"type":"assistant","message":{"content":[{"type":"tool_use","id":"t1",\
                "name":"mcp__baton__report_progress","input":{"done":1,"total":3,"step":"Testing"}}]}}"""))
                .extracting(TurnEvent::type).containsExactly("tool", "signal");
        var tool = (TurnEvent.Tool) StreamJsonEvents.parse("""
                {"type":"assistant","message":{"content":[{"type":"tool_use","id":"t1",\
                "name":"mcp__baton__report_progress","input":{"done":1,"total":3,"step":"Testing"}}]}}""").getFirst();
        assertThat(tool.summary()).isEqualTo("Progress 1/3: Testing");
        assertThat(StreamJsonEvents.parse("""
                {"type":"assistant","message":{"content":[{"type":"tool_use","id":"t1","name":"TodoWrite","input":{"todos":[]}}]}}"""))
                .extracting(TurnEvent::type).containsExactly("tool", "signal");
        assertThat(StreamJsonEvents.parse("""
                {"type":"assistant","message":{"content":[{"type":"tool_use","id":"t1","name":"Bash","input":{"command":"ls"}}]}}"""))
                .extracting(TurnEvent::type).containsExactly("tool");
    }

    @Test
    void counts_the_tool_results_a_line_carries() {
        assertThat(StreamJsonEvents.toolResults("""
                {"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"a"},\
                {"type":"tool_result","tool_use_id":"b"}]}}""")).isEqualTo(2);
        assertThat(StreamJsonEvents.toolResults("{\"type\":\"assistant\",\"message\":{}}")).isZero();
        assertThat(StreamJsonEvents.toolResults("not json \"tool_result\"")).isZero();
    }

    @Test
    void tool_results_are_read_cut_short() {
        var events = StreamJsonEvents.parse("""
                {"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"a","content":"ok"},
                 {"type":"tool_result","tool_use_id":"b","is_error":true,
                  "content":[{"type":"text","text":"boom"},{"type":"image"}]}]}}""".replace("\n", ""));
        assertThat(events).containsExactly(new TurnEvent.ToolResult("ok", false),
                new TurnEvent.ToolResult("boom\n[image]", true));

        var big = "x".repeat(StreamJsonEvents.TOOL_RESULT_MAX + 10);
        var cut = (TurnEvent.ToolResult) StreamJsonEvents.parse(
                "{\"type\":\"user\",\"message\":{\"content\":[{\"type\":\"tool_result\",\"content\":\""
                        + big + "\"}]}}").getFirst();
        assertThat(cut.content()).startsWith("x".repeat(StreamJsonEvents.TOOL_RESULT_MAX)).endsWith("(10 more characters)");
    }
}
