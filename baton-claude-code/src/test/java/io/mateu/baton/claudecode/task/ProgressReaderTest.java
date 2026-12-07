package io.mateu.baton.claudecode.task;

import io.mateu.baton.claudecode.run.StreamJsonEvents;
import io.mateu.baton.claudecode.run.TurnEvent;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProgressReaderTest {

    static TurnEvent.Signal signal(String name, String input) {
        var events = StreamJsonEvents.parse("{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"tool_use\","
                + "\"id\":\"x\",\"name\":\"" + name + "\",\"input\":" + input + "}]}}");
        return (TurnEvent.Signal) events.stream().filter(e -> e instanceof TurnEvent.Signal).findFirst().orElseThrow();
    }

    @Test
    void reads_report_progress_as_said_within_bounds() {
        var reader = new ProgressReader();
        assertThat(reader.read(signal("mcp__baton__report_progress", "{\"done\":1,\"total\":4,\"step\":\"Testing\"}")))
                .isEqualTo(new ProgressReader.Reading(1, 4, "Testing"));
        assertThat(reader.read(signal("mcp__baton__report_progress", "{\"done\":9,\"total\":4,\"step\":\" \"}")))
                .isEqualTo(new ProgressReader.Reading(4, 4, null));
        assertThat(reader.read(signal("mcp__baton__report_progress", "{\"done\":1,\"total\":0}"))).isNull();
        assertThat(reader.read(signal("mcp__baton__report_progress", "{\"step\":\"no numbers\"}"))).isNull();
        // The plan's names, when given; blank ones dropped.
        assertThat(reader.read(signal("mcp__baton__report_progress",
                "{\"done\":0,\"total\":2,\"step\":\"Reading\",\"steps\":[\"Read\",\" \",\"Fix\"]}")))
                .isEqualTo(new ProgressReader.Reading(0, 2, "Reading", List.of("Read", "Fix")));
    }

    @Test
    void reads_claude_codes_todo_list() {
        var reader = new ProgressReader();
        assertThat(reader.read(signal("TodoWrite", """
                {"todos":[{"content":"Read the code","activeForm":"Reading the code","status":"completed"},
                {"content":"Fix it","activeForm":"Fixing it","status":"in_progress"},
                {"content":"Test it","activeForm":"Testing it","status":"pending"}]}""")))
                .isEqualTo(new ProgressReader.Reading(1, 3, "Fixing it", List.of("Read the code", "Fix it", "Test it")));
        assertThat(reader.read(signal("TodoWrite", "{\"todos\":[]}"))).isNull();
    }

    @Test
    void reads_claude_codes_task_tools_one_item_at_a_time() {
        var reader = new ProgressReader();
        assertThat(reader.read(signal("TaskCreate", "{\"subject\":\"Build\",\"activeForm\":\"Building\"}")))
                .isEqualTo(new ProgressReader.Reading(0, 1, "Building", List.of("Build")));
        reader.read(signal("TaskCreate", "{\"subject\":\"Deploy\",\"activeForm\":\"Deploying\"}"));
        reader.read(signal("TaskCreate", "{\"subject\":\"Obsolete\"}"));
        assertThat(reader.read(signal("TaskUpdate", "{\"taskId\":\"3\",\"status\":\"deleted\"}")))
                .isEqualTo(new ProgressReader.Reading(0, 2, "Building", List.of("Build", "Deploy")));
        assertThat(reader.read(signal("TaskUpdate", "{\"taskId\":\"1\",\"status\":\"completed\"}")))
                .isEqualTo(new ProgressReader.Reading(1, 2, "Deploying", List.of("Build", "Deploy")));
        assertThat(reader.read(signal("TaskUpdate", "{\"taskId\":\"7\",\"status\":\"completed\"}"))).isNull();
        assertThat(reader.read(signal("TaskUpdate", "{\"taskId\":\"x\"}"))).isNull();
    }

    @Test
    void keeps_the_question_asked_with_needs_input() {
        var reader = new ProgressReader();
        assertThat(reader.read(signal("mcp__baton__needs_input", "{\"question\":\"  \"}"))).isNull();
        assertThat(reader.question()).isNull();
        reader.read(signal("mcp__baton__needs_input", "{\"question\":\"Which database?\"}"));
        assertThat(reader.question()).isEqualTo("Which database?");
    }

    @Test
    void a_final_answer_needs_its_owner_only_when_it_ends_on_a_question() {
        assertThat(QuestionDetector.question("Done. Tests pass.")).isNull();
        assertThat(QuestionDetector.question("Is it fine? I checked it.\n\nAll done.")).isNull();
        assertThat(QuestionDetector.question("I fixed it.\n\nShould I also open a PR?"))
                .isEqualTo("Should I also open a PR?");
        assertThat(QuestionDetector.question("Fixed.\n\n**Do you want me to deploy it?**"))
                .isEqualTo("**Do you want me to deploy it?**");
        assertThat(QuestionDetector.question("Here:\n\n```\nx = a ? b : c?\n```")).isNull();
        assertThat(QuestionDetector.question(null)).isNull();
        assertThat(QuestionDetector.question("")).isNull();
    }
}
