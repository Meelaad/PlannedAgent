package ca.yorku.plannedagent.app;

import ca.yorku.plannedagent.commands.AddBlockCommand;
import ca.yorku.plannedagent.model.FixedEvent;
import ca.yorku.plannedagent.model.Priority;
import ca.yorku.plannedagent.model.Task;
import ca.yorku.plannedagent.model.TimeBlock;
import ca.yorku.plannedagent.model.Workspace;

import java.time.Clock;
import java.time.LocalDate;

/** A repeatable starting week, relative to the session date. */
final class EvalSampleWeek {

    private EvalSampleWeek() {
    }

    static Workspace create(Clock clock) {
        LocalDate day = LocalDate.now(clock);
        Workspace workspace = new Workspace();
        workspace.addTask(new Task("EECS 3311 Stage 3 report", 180, day.plusDays(3).atTime(17, 0), Priority.HIGH, false));
        workspace.addTask(new Task("MATH 1090 assignment 4", 120, day.plusDays(2).atTime(23, 0), Priority.MEDIUM, false));
        Task reading = new Task("Read chapter 6 for EECS 3101", 60, day.plusDays(5).atTime(12, 0), Priority.LOW, false);
        workspace.addTask(reading);
        workspace.addTask(new Task("Run in the park", 45, null, Priority.LOW, true));
        Task groceries = new Task("Buy groceries", 30, day.plusDays(4).atTime(20, 0), Priority.MEDIUM, false);
        workspace.addTask(groceries);
        workspace.addEvent(new FixedEvent("EECS 3311 lecture", day.plusDays(1).atTime(10, 0), day.plusDays(1).atTime(11, 30)));
        workspace.addEvent(new FixedEvent("Shift at the campus bookstore", day.plusDays(1).atTime(17, 0), day.plusDays(1).atTime(21, 0)));
        workspace.addEvent(new FixedEvent("MATH 1090 tutorial", day.plusDays(2).atTime(13, 0), day.plusDays(2).atTime(14, 0)));
        workspace.addEvent(new FixedEvent("Dentist appointment", day.plusDays(3).atTime(9, 0), day.plusDays(3).atTime(10, 0)));
        addBlock(workspace, reading, day.plusDays(1), 13, 0);
        addBlock(workspace, groceries, day.plusDays(2), 18, 0);
        return workspace;
    }

    private static void addBlock(Workspace workspace, Task task, LocalDate day, int hour, int minute) {
        var start = day.atTime(hour, minute);
        new AddBlockCommand(new TimeBlock(workspace.newId("b"), task.getId(), start,
                start.plusMinutes(task.getMinutes())), task.getTitle()).execute(workspace);
    }
}
