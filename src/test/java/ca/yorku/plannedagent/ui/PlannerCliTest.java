package ca.yorku.plannedagent.ui;

import ca.yorku.plannedagent.agent.ScriptedLlm;
import ca.yorku.plannedagent.app.PlannerFacade;
import ca.yorku.plannedagent.model.Workspace;
import ca.yorku.plannedagent.services.Forecast;
import ca.yorku.plannedagent.services.JsonStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

class PlannerCliTest {

    private static final ZoneId ZONE = ZoneId.of("America/Toronto");
    private static final Clock CLOCK = Clock.fixed(LocalDateTime.of(2026, 11, 3, 9, 0).atZone(ZONE).toInstant(), ZONE);

    @TempDir
    Path dir;

    private PlannerFacade facade;

    @Test
    void addFromTextAsksBeforeSaving() {
        facade = facade(new ScriptedLlm("{\"tasks\": [{\"title\": \"EECS report\", \"minutes\": 180, "
                + "\"deadline\": \"2026-11-06T23:59\", \"priority\": \"HIGH\"}]}"));

        String output = run("y\n", "add", "EECS report Friday about 3 hours");

        assertTrue(output.contains("1. EECS report | 180 min | due Fri Nov 6 23:59 | HIGH"));
        assertTrue(output.contains("Saved."));
        assertEquals(1, facade.getWorkspace().getTasks().size());
    }

    @Test
    void answeringNoSavesNothing() {
        facade = facade(new ScriptedLlm("{\"tasks\": [{\"title\": \"Gym\"}]}"));
        run("n\n", "add", "gym");
        assertTrue(facade.getWorkspace().getTasks().isEmpty());
    }

    @Test
    void aiDownPointsToTheManualCommand() {
        facade = facade(new ScriptedLlm());
        String output = run("", "add", "gym");
        assertTrue(output.contains("The AI is not available"));
        assertTrue(output.contains("new \"<title>\""));
    }

    @Test
    void manualTaskThenScheduleWithYes() {
        facade = facade(new ScriptedLlm());
        run("", "new", "Read", "chapter", "4", "--minutes", "45", "--priority", "low");
        String output = run("", "schedule", "--strategy", "shortest", "--yes");

        assertTrue(output.contains("Add 'Read chapter 4' Tue Nov 3 09:00-09:45"));
        assertTrue(output.contains("Applied 1 change."));
        assertEquals("SCHEDULED", facade.getWorkspace().getTask("t1").getStatus());
    }

    @Test
    void scheduleWithoutAnswerIsDiscarded() {
        facade = facade(new ScriptedLlm());
        run("", "new", "Read", "--minutes", "45");
        String output = run("", "schedule");
        assertTrue(output.contains("Discarded."));
        assertNull(facade.getPending());
    }

    @Test
    void eventsAndWeek() {
        facade = facade(new ScriptedLlm());
        run("", "event", "add", "EECS 3311 lecture", "2026-11-04T10:00", "2026-11-04T11:30");
        String week = run("", "week");
        assertTrue(week.contains("Wed Nov 4"));
        assertTrue(week.contains("10:00-11:30  EECS 3311 lecture (event)"));
        assertTrue(run("", "event", "add", "Bad", "tomorrow", "later").contains("Error: start must look like"));
    }

    @Test
    void askShowsToolUseAndTheProposal() {
        facade = facade(new ScriptedLlm(
                "{\"tool\": \"schedule_tasks\", \"args\": {}}",
                "{\"answer\": \"Your week is ready.\"}"));
        run("", "new", "Gym", "--minutes", "60");

        String output = run("y\n", "ask", "plan", "my", "week");

        assertTrue(output.contains("... using schedule_tasks"));
        assertTrue(output.contains("Your week is ready."));
        assertTrue(output.contains("Applied 1 change."));
    }

    @Test
    void doneTwiceShowsTheStateError() {
        facade = facade(new ScriptedLlm());
        run("", "new", "Quiz", "--minutes", "30");
        run("", "done", "t1");
        assertTrue(run("", "done", "t1").contains("Error: 'Quiz' is already done"));
    }

    @Test
    void conflictsAndUndo() {
        facade = facade(new ScriptedLlm());
        assertTrue(run("", "conflicts").contains("No conflicts found."));
        assertTrue(run("", "undo").contains("Nothing to undo."));
    }

    @Test
    void exportAndReport() throws Exception {
        facade = facade(new ScriptedLlm());
        run("", "new", "Gym", "--minutes", "60");
        run("", "schedule", "--yes");
        run("", "done", "t1");

        assertTrue(run("", "export", dir.resolve("week.ics").toString()).contains("Exported 1 entries"));
        assertTrue(java.nio.file.Files.readString(dir.resolve("week.ics")).contains("SUMMARY:Gym"));

        String report = run("", "report");
        assertTrue(report.contains("Done:         1 tasks, 60 min"));
        assertTrue(report.contains("(template summary)"));
    }

    @Test
    void reviewAsksAboutTodaysBlocks() {
        facade = facade(new ScriptedLlm());
        run("", "new", "Read", "--minutes", "30");
        run("", "new", "Gym", "--minutes", "60");
        run("", "schedule", "--yes");

        String output = run("d\nm\nn\n", "review");

        assertTrue(output.contains("t1  Read  09:00-09:30  done, missed or skip?"));
        assertTrue(output.contains("The AI is not available"));
        assertTrue(output.contains("Discarded."));
        assertEquals("DONE", facade.getWorkspace().getTask("t1").getStatus());
        assertEquals("MISSED", facade.getWorkspace().getTask("t2").getStatus());
    }

    @Test
    void reviewWithOptionsAndNothingToReview() {
        facade = facade(new ScriptedLlm());
        assertTrue(run("", "review").contains("Nothing to review today."));
        run("", "new", "Read", "--minutes", "30");
        run("", "schedule", "--yes");
        assertTrue(run("", "review", "--done", "t1").contains("Review saved: 1 done."));
    }

    @Test
    void unknownCommandShowsHelp() {
        facade = facade(new ScriptedLlm());
        String output = run("", "fly");
        assertTrue(output.contains("Unknown command 'fly'"));
        assertTrue(output.contains("Usage: plannedagent"));
    }

    @Test
    void askReadsTheTaskFromAFile() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"schedule_tasks\", \"args\": {}}",
                "{\"answer\": \"Your week is ready.\"}");
        facade = facade(llm);
        run("", "new", "Gym", "--minutes", "60");
        Path task = Files.writeString(dir.resolve("task.txt"), "Plan my week.\nKeep Sunday free.\n");

        String output = run("y\n", "ask", "--input", task.toString());

        assertTrue(String.join("\n", llm.requests.get(0).messages).contains("Plan my week.\nKeep Sunday free."));
        assertTrue(output.contains("Your week is ready."));
        assertTrue(output.contains("Applied 1 change."));
    }

    @Test
    void inputWithoutACommandRunsTheAgent() throws Exception {
        facade = facade(new ScriptedLlm(
                "{\"tool\": \"schedule_tasks\", \"args\": {}}",
                "{\"answer\": \"Your week is ready.\"}"));
        run("", "new", "Gym", "--minutes", "60");
        Path task = Files.writeString(dir.resolve("task.txt"), "plan my week");

        String output = run("", "--input", task.toString(), "--yes");

        assertTrue(output.contains("... using schedule_tasks"));
        assertTrue(output.contains("Applied 1 change."));
    }

    @Test
    void standardInputNeedsYesToApply() {
        String reply = "{\"tasks\": [{\"title\": \"Gym\", \"minutes\": 60}]}";
        facade = facade(new ScriptedLlm(reply, reply));

        String output = run("gym for an hour\n", "add", "--input", "-");
        assertTrue(output.contains("add --yes to apply"));
        assertTrue(facade.getWorkspace().getTasks().isEmpty());

        assertTrue(run("gym for an hour\n", "add", "--input", "-", "--yes").contains("Saved."));
        assertEquals(1, facade.getWorkspace().getTasks().size());
    }

    @Test
    void readsUtf16FilesFromWindowsPowerShell() throws Exception {
        ScriptedLlm llm = new ScriptedLlm("{\"tasks\": [{\"title\": \"Café shift\", \"minutes\": 60}]}");
        facade = facade(llm);
        Path file = Files.write(dir.resolve("tasks.txt"), "\uFEFFcafé shift tomorrow\r\n".getBytes(StandardCharsets.UTF_16LE));

        assertTrue(run("", "add", "--input", file.toString(), "--yes").contains("Saved."));
        assertTrue(String.join("\n", llm.requests.get(0).messages).contains("café shift tomorrow"));
    }

    @Test
    void badInputIsExplained() throws Exception {
        facade = facade(new ScriptedLlm());
        Path empty = Files.writeString(dir.resolve("empty.txt"), "  \n");
        Path binary = Files.write(dir.resolve("data.bin"), new byte[]{(byte) 0xC3, (byte) 0x28});
        Path big = Files.writeString(dir.resolve("big.txt"), "x".repeat(PlannerCli.MAX_INPUT + 1));

        assertTrue(run("", "ask", "--input", dir.resolve("missing.txt").toString()).contains("Error: No such file"));
        assertTrue(run("", "ask", "--input", empty.toString()).contains("is empty"));
        assertTrue(run("", "ask", "--input", binary.toString()).contains("is not a text file"));
        assertTrue(run("", "ask", "--input", big.toString()).contains("is too long"));
        assertTrue(run("", "ask", "hello", "--input", empty.toString()).contains("not both"));
        assertTrue(run("", "ask", "--input").contains("--input needs a file name"));
        assertTrue(run("", "tasks", "--input", empty.toString()).contains("--input works with add and ask"));
        assertTrue(run("", "--yes").contains("Unknown command '--yes'"));
    }

    @Test
    void optionParsing() {
        PlannerCli.Args args = PlannerCli.Args.parse(new String[]{"Gym", "--minutes", "60", "--outdoor", "now", "--yes"});
        assertEquals("Gym now", args.text("x"));
        assertEquals("60", args.option("minutes", null));
        assertTrue(args.flag("outdoor"));
        assertTrue(args.flag("yes"));
    }

    private String run(String input, String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new PlannerCli(facade, new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(bytes, true, StandardCharsets.UTF_8)).run(args);
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private PlannerFacade facade(ScriptedLlm llm) {
        return new PlannerFacade(new Workspace(), llm, new JsonStorage(dir.resolve("workspace.json")),
                (from, to) -> Forecast.none(), CLOCK);
    }
}
