package ca.yorku.plannedagent.app;

import ca.yorku.plannedagent.agent.AgentReply;
import ca.yorku.plannedagent.agent.ScriptedLlm;
import ca.yorku.plannedagent.commands.Proposal;
import ca.yorku.plannedagent.model.Conflict;
import ca.yorku.plannedagent.model.FixedEvent;
import ca.yorku.plannedagent.model.Preference;
import ca.yorku.plannedagent.model.Priority;
import ca.yorku.plannedagent.model.Task;
import ca.yorku.plannedagent.model.Workspace;
import ca.yorku.plannedagent.services.Forecast;
import ca.yorku.plannedagent.services.JsonStorage;
import ca.yorku.plannedagent.services.WeatherService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlannerFacadeTest {

    static final ZoneId ZONE = ZoneId.of("America/Toronto");
    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 2, 9, 0);
    static final Clock CLOCK = Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE);
    static final WeatherService DRY = (from, to) -> Forecast.none();

    @TempDir
    Path dir;

    private JsonStorage storage;
    private List<String> heard;

    @BeforeEach
    void setUp() {
        storage = new JsonStorage(dir.resolve("workspace.json"));
        heard = new ArrayList<>();
    }

    @Test
    void addTaskSavesAndNotifies() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Report", 120, NOW.plusDays(3), Priority.HIGH, false));

        assertEquals(1, storage.load().getTasks().size());
        assertEquals(List.of("TASKS Added task 'Report'"), heard);
    }

    @Test
    void invalidTasksAreNotSaved() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> facade.saveTasks(List.of(new Task("Ok", 30, null, null, false),
                        new Task("Old", 30, NOW.minusDays(1), null, false))));
        assertTrue(e.getMessage().contains("'Old'"));
        assertTrue(facade.getWorkspace().getTasks().isEmpty());
    }

    @Test
    void tasksFromTextThenSave() {
        ScriptedLlm llm = new ScriptedLlm("{\"tasks\": [{\"title\": \"Groceries\", \"minutes\": 45}]}");
        PlannerFacade facade = facade(llm, DRY);

        List<Task> tasks = facade.tasksFromText("groceries");
        assertTrue(facade.getWorkspace().getTasks().isEmpty());
        facade.saveTasks(tasks);

        assertEquals("Groceries", facade.getWorkspace().getTask("t1").getTitle());
        assertTrue(llm.requests.get(0).system.contains("Monday 2026-11-02"));
    }

    @Test
    void completeTwiceIsRefusedByTheState() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Quiz", 30, null, null, false));
        facade.completeTask("t1");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> facade.completeTask("t1"));
        assertEquals("'Quiz' is already done", e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> facade.completeTask("t9"));
    }

    @Test
    void autoScheduleThenApplyThenUndo() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addEvent(new FixedEvent("Lecture", NOW, NOW.plusMinutes(90)));
        facade.addTask(new Task("Report", 120, NOW.plusDays(3), Priority.HIGH, false));

        Proposal proposal = facade.autoSchedule("deadline");
        assertTrue(proposal.getSummary().startsWith("Auto-schedule (deadline first): 1 new block."));
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());

        assertEquals("Applied 1 change", facade.applyProposal());
        assertEquals(NOW.plusMinutes(90), facade.getWorkspace().getPlan().getBlocks().get(0).getStart());
        assertEquals("SCHEDULED", facade.getWorkspace().getTask("t2").getStatus());
        assertEquals(1, storage.load().getPlan().getBlocks().size());

        assertTrue(facade.undo());
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
        assertEquals("TODO", storage.load().getTask("t2").getStatus());
        assertTrue(facade.redo());
        assertFalse(facade.redo());
    }

    @Test
    void undoWorksInTheNextRun() {
        PlannerFacade first = facade(new ScriptedLlm(), DRY);
        first.addTask(new Task("Report", 60, null, null, false));
        first.autoSchedule("deadline");
        first.applyProposal();

        PlannerFacade second = new PlannerFacade(storage.load(), new ScriptedLlm(), storage, DRY, CLOCK);
        assertTrue(second.undo());
        assertEquals("TODO", second.getWorkspace().getTask("t1").getStatus());
        assertTrue(storage.load().getPlan().getBlocks().isEmpty());

        PlannerFacade third = new PlannerFacade(storage.load(), new ScriptedLlm(), storage, DRY, CLOCK);
        assertTrue(third.redo());
        assertEquals(1, storage.load().getPlan().getBlocks().size());
    }

    @Test
    void reviewMarksTasksAndTheAgentReschedulesMissedOnes() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"schedule_tasks\", \"args\": {}}",
                "{\"answer\": \"I found a new time for Gym.\"}");
        PlannerFacade facade = scheduledFacade(llm);

        AgentReply reply = facade.reviewDay(List.of("t1"), List.of("t2"));

        Workspace workspace = facade.getWorkspace();
        assertEquals("DONE", workspace.getTask("t1").getStatus());
        assertEquals("MISSED", workspace.getTask("t2").getStatus());
        assertEquals(NOW, workspace.getTask("t2").getMissedAt());
        assertTrue(workspace.getPlan().blocksFor("t2").isEmpty());
        assertEquals(1, workspace.getPlan().blocksFor("t1").size());
        assertTrue(llm.requests.get(0).messages.get(0).contains("'Gym' (t2)"));
        assertEquals("I found a new time for Gym.", reply.text);
        assertEquals(1, reply.proposal.getCommands().size());
        assertSame(reply.proposal, facade.getPending());

        facade.applyProposal();
        assertEquals("SCHEDULED", workspace.getTask("t2").getStatus());
    }

    @Test
    void reviewFallsBackToAutoScheduleWithoutAi() {
        PlannerFacade facade = scheduledFacade(new ScriptedLlm());

        AgentReply reply = facade.reviewDay(List.of(), List.of("t2"));

        assertTrue(reply.text.startsWith("The AI is not available"));
        assertEquals(1, reply.proposal.getCommands().size());
    }

    @Test
    void reviewWithOnlyDoneTasksNeedsNoAi() {
        PlannerFacade facade = scheduledFacade(new ScriptedLlm());
        AgentReply reply = facade.reviewDay(List.of("t1", "t2"), List.of());
        assertEquals("Review saved: 2 done. Nice work!", reply.text);
        assertNull(reply.proposal);
    }

    @Test
    void reviewIsAllOrNothing() {
        PlannerFacade facade = scheduledFacade(new ScriptedLlm());
        Task neverPlanned = new Task("Never planned", 30, null, null, false);
        facade.addTask(neverPlanned);

        assertThrows(IllegalStateException.class,
                () -> facade.reviewDay(List.of("t1"), List.of(neverPlanned.getId())));
        assertEquals("SCHEDULED", facade.getWorkspace().getTask("t1").getStatus());
        assertThrows(IllegalArgumentException.class, () -> facade.reviewDay(List.of("t1"), List.of("t1")));
        assertThrows(IllegalArgumentException.class, () -> facade.reviewDay(List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> facade.reviewDay(List.of("t9"), List.of()));
    }

    @Test
    void undoAfterReviewSkipsWhatCannotBeUndone() {
        PlannerFacade facade = scheduledFacade(new ScriptedLlm());
        facade.reviewDay(List.of(), List.of("t2"));
        facade.discardProposal();

        IllegalStateException e = assertThrows(IllegalStateException.class, facade::undo);
        assertTrue(e.getMessage().contains("can no longer be undone"));
        assertFalse(facade.undo());
        assertFalse(new PlannerFacade(storage.load(), new ScriptedLlm(), storage, DRY, CLOCK).undo());
    }

    private PlannerFacade scheduledFacade(ScriptedLlm llm) {
        PlannerFacade facade = facade(llm, DRY);
        facade.addTask(new Task("Report", 60, null, null, false));
        facade.addTask(new Task("Gym", 60, null, null, false));
        facade.autoSchedule("deadline");
        facade.applyProposal();
        return facade;
    }

    @Test
    void unknownStrategyFallsBackWithAWarning() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Report", 60, null, null, false));
        Proposal proposal = facade.autoSchedule("random");
        assertTrue(proposal.getSummary().contains("deadline first"));
        assertTrue(proposal.getSummary().contains("unknown strategy 'random'"));
    }

    @Test
    void schedulingWorksWithoutWeather() {
        PlannerFacade facade = facade(new ScriptedLlm(), (from, to) -> {
            throw new IOException("offline");
        });
        facade.addTask(new Task("Run", 45, null, null, true));
        Proposal proposal = facade.autoSchedule("deadline");
        assertEquals(1, proposal.getCommands().size());
        assertTrue(proposal.getSummary().contains("weather service is not available"));

        facade.checkConflicts();
        assertTrue(heard.stream().anyMatch(h -> h.startsWith("WARNING")));
    }

    @Test
    void nothingToApplyOrDiscard() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        assertThrows(IllegalStateException.class, facade::applyProposal);
        facade.discardProposal();
        assertFalse(facade.undo());
    }

    @Test
    void conflictingProposalCannotBeApplied() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"move_task\", \"args\": {\"blockId\": \"b3\", \"day\": \"2026-11-02\", \"time\": \"10:00\"}}",
                "{\"answer\": \"That clashes with your lecture.\"}");
        PlannerFacade facade = facade(llm, DRY);
        facade.addEvent(new FixedEvent("Lecture", NOW.plusHours(1), NOW.plusHours(2)));
        facade.addTask(new Task("Gym", 60, null, null, false));
        facade.autoSchedule("deadline");
        facade.applyProposal();
        String blockId = facade.getWorkspace().getPlan().getBlocks().get(0).getId();
        assertEquals("b3", blockId);

        AgentReply reply = facade.chat("move gym to 10");

        assertTrue(reply.proposal.hasConflicts());
        assertThrows(IllegalStateException.class, facade::applyProposal);
    }

    @Test
    void chatSavesNewPreferences() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"remember_preference\", \"args\": {\"rule\": \"NO_WORK_AFTER\", \"value\": \"22:00\"}}",
                "{\"answer\": \"Saved.\"}");
        PlannerFacade facade = facade(llm, DRY);

        facade.chat("I never study after 10pm");

        assertEquals("22:00", storage.load().getPreferences().get(0).getValue());
        assertTrue(heard.contains("PREFERENCES Preferences: no work after 22:00"));
    }

    @Test
    void newRuleDiscardsWaitingProposalThatBreaksIt() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"remember_preference\", \"args\": {\"rule\": \"NO_WORK_AFTER\", \"value\": \"21:00\"}}",
                "{\"answer\": \"Saved.\"}", "{\"answer\": \"Please ask me to plan again.\"}");
        PlannerFacade facade = facade(llm, DRY);
        facade.addTask(new Task("MATH 1090 assignment 4", 120, NOW.plusDays(2), Priority.MEDIUM, false));
        facade.addEvent(new FixedEvent("Daytime commitments", NOW, NOW.withHour(20)));
        facade.autoSchedule("deadline");
        assertNotNull(facade.getPending());

        AgentReply reply = facade.chat("Before I decide, save a rule: no work after 21:00");

        assertNull(facade.getPending());
        assertNull(reply.proposal);
        assertTrue(reply.text.startsWith("Saved.\n"));
        assertTrue(reply.text.contains("The waiting proposal breaks your new rule"));
        assertTrue(reply.text.contains("no work after 21:00"));
        assertTrue(reply.text.contains("'MATH 1090 assignment 4' at Mon Nov 2 20:00-22:00"));
        assertTrue(reply.text.contains("I discarded it. Ask me to plan again."));
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
        assertEquals("TODO", facade.getWorkspace().getTask("t1").getStatus());
        assertEquals("21:00", storage.load().getPreferences().get(0).getValue());
        assertTrue(heard.contains("PROPOSAL discarded"));
        assertFalse(facade.undo());

        facade.chat("What happened to the proposal?");
        assertTrue(llm.requests.get(2).conversation().contains("I discarded it. Ask me to plan again."));
    }

    @Test
    void newRuleKeepsWaitingProposalThatStillFits() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"remember_preference\", \"args\": {\"rule\": \"NO_WORK_AFTER\", \"value\": \"21:00\"}}",
                "{\"answer\": \"Saved.\"}");
        PlannerFacade facade = facade(llm, DRY);
        facade.addTask(new Task("MATH 1090 assignment 4", 120, NOW.plusDays(2), Priority.MEDIUM, false));
        Proposal proposal = facade.autoSchedule("deadline");

        AgentReply reply = facade.chat("Before I decide, save a rule: no work after 21:00");

        assertSame(proposal, facade.getPending());
        assertEquals("Saved.", reply.text);
        assertNull(reply.proposal);
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
        assertEquals("TODO", facade.getWorkspace().getTask("t1").getStatus());
        assertEquals("Applied 1 change", facade.applyProposal());
        assertEquals(NOW, facade.getWorkspace().getPlan().getBlocks().get(0).getStart());
        assertTrue(facade.undo());
        assertEquals("TODO", facade.getWorkspace().getTask("t1").getStatus());
    }

    @Test
    void applyRefusesMoveProposalThatBreaksRuleSavedAfterItWasMade() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"move_task\", \"args\": {\"blockId\": \"b2\", \"day\": \"2026-11-02\", \"time\": \"20:00\"}}",
                "{\"answer\": \"Ready to apply.\"}");
        PlannerFacade facade = facade(llm, DRY);
        facade.addTask(new Task("MATH 1090 assignment 4", 120, NOW.plusDays(2), Priority.MEDIUM, false));
        facade.autoSchedule("deadline");
        facade.applyProposal();
        AgentReply reply = facade.chat("Move the assignment to 20:00 today");
        assertFalse(reply.proposal.hasConflicts());
        facade.getWorkspace().addPreference(new Preference(Preference.NO_WORK_AFTER, "21:00", "Finish by nine"));
        storage.save(facade.getWorkspace());

        IllegalStateException error = assertThrows(IllegalStateException.class, facade::applyProposal);

        assertTrue(error.getMessage().contains("breaks a saved rule, so I discarded it"));
        assertTrue(error.getMessage().contains("no work after 21:00"));
        assertTrue(error.getMessage().contains("MATH 1090 assignment 4"));
        assertNull(facade.getPending());
        assertTrue(heard.contains("PROPOSAL discarded"));
        assertEquals(NOW, facade.getWorkspace().getPlan().find("b2").getStart());
        assertEquals("SCHEDULED", facade.getWorkspace().getTask("t1").getStatus());
        assertEquals(NOW, storage.load().getPlan().find("b2").getStart());
        assertTrue(facade.undo());
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
    }

    @Test
    void chatWithoutAiGivesAHelpfulReply() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        AgentReply reply = facade.chat("plan my week");
        assertTrue(reply.text.startsWith("The AI is not available right now"));
        assertNull(reply.proposal);
    }

    @Test
    void proposalMadeBeforeARuleInTheSameTurnIsDiscarded() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"schedule_tasks\", \"args\": {}}",
                "{\"tool\": \"remember_preference\", \"args\": {\"rule\": \"NO_WORK_AFTER\", \"value\": \"21:00\"}}",
                "{\"answer\": \"Here is your plan.\"}");
        PlannerFacade facade = facade(llm, DRY);
        facade.addTask(new Task("MATH 1090 assignment 4", 120, NOW.plusDays(2), Priority.MEDIUM, false));
        facade.addEvent(new FixedEvent("Daytime commitments", NOW, NOW.withHour(20)));

        AgentReply reply = facade.chat("Plan my week, and I never work after 21:00");

        assertNull(reply.proposal);
        assertNull(facade.getPending());
        assertTrue(reply.text.contains("That proposal breaks your new rule"));
        assertTrue(reply.text.endsWith("21:00. I discarded it. Ask me to plan again."));
        assertTrue(heard.stream().noneMatch(h -> h.startsWith("PROPOSAL")));
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
        assertEquals("21:00", storage.load().getPreferences().get(0).getValue());

        PlannerFacade waiting = facade(new ScriptedLlm(
                "{\"tool\": \"schedule_tasks\", \"args\": {}}",
                "{\"tool\": \"remember_preference\", \"args\": {\"rule\": \"NO_WORK_AFTER\", \"value\": \"21:00\"}}",
                "{\"answer\": \"Here is your plan.\"}"), DRY);
        waiting.addTask(new Task("MATH 1090 assignment 4", 120, NOW.plusDays(2), Priority.MEDIUM, false));
        waiting.addEvent(new FixedEvent("Daytime commitments", NOW, NOW.withHour(20)));
        waiting.autoSchedule("deadline");
        assertNotNull(waiting.getPending());

        AgentReply both = waiting.chat("Plan it again, and I never work after 21:00");

        assertNull(both.proposal);
        assertNull(waiting.getPending());
        assertTrue(both.text.contains("That proposal breaks your new rule"));
        assertTrue(both.text.endsWith("I discarded it, and the proposal that was waiting before it. Ask me to plan again."));
        assertTrue(waiting.getWorkspace().getPlan().getBlocks().isEmpty());
    }

    @Test
    void ruleChangeWithStaleWaitingProposalDoesNotBreakChat() {
        ScriptedLlm llm = new ScriptedLlm(
                "{\"tool\": \"remember_preference\", \"args\": {\"rule\": \"NO_WORK_AFTER\", \"value\": \"21:00\"}}",
                "{\"answer\": \"Saved.\"}");
        PlannerFacade facade = facade(llm, DRY);
        facade.addTask(new Task("Report", 60, null, null, false));
        facade.autoSchedule("deadline");
        facade.deleteTask("t1");

        AgentReply reply = facade.chat("No work after 21:00");

        assertTrue(reply.text.startsWith("Saved.\n"));
        assertTrue(reply.text.contains("The waiting proposal no longer matches the plan. I discarded it."));
        assertNull(reply.proposal);
        assertNull(facade.getPending());
        assertTrue(heard.contains("PROPOSAL discarded"));
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
    }

    @Test
    void applyRefusesProposalThatOverlapsAnEventAddedWhileItWaited() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Report", 60, null, null, false));
        facade.autoSchedule("deadline");
        facade.addEvent(new FixedEvent("Dentist", NOW, NOW.plusHours(2)));

        IllegalStateException e = assertThrows(IllegalStateException.class, facade::applyProposal);

        assertTrue(e.getMessage().startsWith("This proposal no longer fits the plan, so I discarded it"));
        assertTrue(e.getMessage().contains("Dentist"));
        assertNull(facade.getPending());
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
    }

    @Test
    void applyRefusesProposalThatMissesADeadlineMovedWhileItWaited() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Report", 60, NOW.plusDays(3), null, false));
        facade.autoSchedule("deadline");
        Task earlier = facade.getWorkspace().getTasks().get(0).copy();
        earlier.setDeadline(NOW.plusMinutes(30));
        facade.updateTask(earlier);

        IllegalStateException e = assertThrows(IllegalStateException.class, facade::applyProposal);

        assertTrue(e.getMessage().startsWith("This proposal no longer fits the plan, so I discarded it"));
        assertTrue(e.getMessage().contains("Report"));
        assertNull(facade.getPending());
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
    }

    @Test
    void staleProposalIsRejectedSafely() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Report", 60, null, null, false));
        facade.autoSchedule("deadline");
        facade.completeTask("t1");

        IllegalStateException e = assertThrows(IllegalStateException.class, facade::applyProposal);
        assertTrue(e.getMessage().startsWith("The plan changed"));
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
        assertNull(facade.getPending());

        PlannerFacade deleted = facade(new ScriptedLlm(), DRY);
        deleted.addTask(new Task("Report", 60, null, null, false));
        deleted.autoSchedule("deadline");
        deleted.deleteTask("t1");
        heard.clear();

        IllegalStateException gone = assertThrows(IllegalStateException.class, deleted::applyProposal);
        assertTrue(gone.getMessage().startsWith("The plan changed"));
        assertTrue(deleted.getWorkspace().getPlan().getBlocks().isEmpty());
        assertNull(deleted.getPending());
        assertEquals(List.of("PROPOSAL discarded"), heard);
    }

    @Test
    void newLengthFreesTheSlot() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Report", 60, null, null, false));
        facade.autoSchedule("deadline");
        facade.applyProposal();

        Task edited = facade.getWorkspace().getTask("t1").copy();
        edited.setMinutes(90);
        facade.updateTask(edited);

        assertEquals("TODO", facade.getWorkspace().getTask("t1").getStatus());
        assertTrue(facade.getWorkspace().getPlan().getBlocks().isEmpty());
    }

    @Test
    void deleteRemovesTaskAndBlocks() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addTask(new Task("Report", 60, null, null, false));
        facade.autoSchedule("deadline");
        facade.applyProposal();
        facade.deleteTask("t1");
        Workspace saved = storage.load();
        assertTrue(saved.getTasks().isEmpty());
        assertTrue(saved.getPlan().getBlocks().isEmpty());
    }

    @Test
    void conflictCheckFindsOverlappingEvents() {
        PlannerFacade facade = facade(new ScriptedLlm(), DRY);
        facade.addEvent(new FixedEvent("Shift", NOW, NOW.plusHours(4)));
        facade.addEvent(new FixedEvent("Lab", NOW.plusHours(1), NOW.plusHours(2)));
        List<Conflict> conflicts = facade.checkConflicts();
        assertEquals(Conflict.OVERLAP, conflicts.get(0).getType());
    }

    @Test
    void activityLogWritesOneCleanLine() throws Exception {
        Path log = dir.resolve("logs/activity.log");
        ActivityLog activity = new ActivityLog(log, CLOCK);
        activity.update(EventBus.AGENT, "using get_tasks\nfake line");
        activity.update(EventBus.PLAN, "Applied 2 changes");

        List<String> lines = Files.readAllLines(log);
        assertEquals(List.of("2026-11-02T09:00 AGENT using get_tasks / fake line", "2026-11-02T09:00 PLAN Applied 2 changes"),
                lines);
    }

    private PlannerFacade facade(ScriptedLlm llm, WeatherService weather) {
        PlannerFacade facade = new PlannerFacade(new Workspace(), llm, storage, weather, CLOCK);
        facade.subscribe((type, message) -> heard.add(type + " " + message));
        return facade;
    }
}
