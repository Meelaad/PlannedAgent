Implemented `--eval-session` with persistent state, the sample week in temporary storage, confirmations across turns, a 90-second LLM budget, and model/tool tracing. GUI and CLI behavior remain unchanged.

Added [kuma/](C:/Users/<me>/IdeaProjects/PlannedAgent/kuma) with the template files, Java 21 and Toronto time zone. `requirement.md` remains unchanged. The built jar is also copied to `kuma/my-agent.jar`.

`./mvnw -q package` succeeded: **216 tests passed**—199 existing plus 17 new, with zero failures or errors. Executable-jar protocol and local OTLP export checks also passed.

Run:
```powershell
java -jar target/plannedagent.jar --eval-session
```