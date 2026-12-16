Implemented in `PlannerFacade`:

- Rule changes recheck waiting proposals. Violations discard the proposal and append task, time and rule details to the reply and conversation memory.
- `applyProposal()` independently refuses proposals that violate current saved rules.
- Added the three requested tests, reusing `ConflictChecker.checkChanges()`.

EvalSession, prompts and tools are unchanged.

`.\mvnw.cmd package` failed before Maven started:
```text
Cannot index into a null array.
Cannot start maven from wrapper
```

I stopped as requested. The three new tests are **not yet verified**; please run the build in your terminal.