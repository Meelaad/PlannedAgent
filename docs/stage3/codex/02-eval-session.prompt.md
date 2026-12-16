Thanks, that matches what I expected. Now please add the KUMA evaluation entry point to PlannedAgent. Use the template's EvalMain.java, EvalTrace.java and java_session.py (in C:\Users\<me>\IdeaProjects\KUMA-Java\course-demo) as the reference for the protocol.

What I want:

1. java -jar target/plannedagent.jar --eval-session starts the eval session. App.main should check for it first, so it never opens the GUI or the CLI. Everything else in App stays the same.

2. One session per process. Create the PlannerFacade once and send every input through facade.chat(), so the conversation memory, tasks, plan, preferences and the pending proposal carry over between inputs. Use a new temp folder for the data (never ~/.plannedagent), and use App.createLlm(config) for the model so PLANNER_LLM, GEMINI_MODEL and the other settings work like in the app.

3. Start the workspace from a fixed sample week built relative to today, so the evaluation has something to work with. Use the real model and command classes so task states stay consistent. D is today's date:
   Tasks:
   - "EECS 3311 Stage 3 report", 180 min, due D+3 17:00, HIGH
   - "MATH 1090 assignment 4", 120 min, due D+2 23:00, MEDIUM
   - "Read chapter 6 for EECS 3101", 60 min, due D+5 12:00, LOW
   - "Run in the park", 45 min, no deadline, LOW, outdoor
   - "Buy groceries", 30 min, due D+4 20:00, MEDIUM
   Fixed events:
   - "EECS 3311 lecture", D+1 10:00-11:30
   - "Shift at the campus bookstore", D+1 17:00-21:00
   - "MATH 1090 tutorial", D+2 13:00-14:00
   - "Dentist appointment", D+3 09:00-10:00
   Planned blocks: "Read chapter 6 for EECS 3101" on D+1 13:00-14:00 and "Buy groceries" on D+2 18:00-18:30.
   No saved preferences at the start.

4. Protocol: read one UTF-8 JSON line at a time from stdin ({"id", "input", "otlp"}) until EOF, and write exactly one JSON line back ({"id", "output", "telemetry_export_ok"}) with the same id, then flush. Use Gson (already in the pom), not org.json. stdout is only for these lines: at the start of the session point System.out at System.err so nothing else can end up on stdout, and keep the real stdout for the replies. A line that is not valid JSON or has no id or input is a protocol error: print why on stderr and exit 1. At EOF close everything and exit 0.

5. Proposals: the agent only proposes plan changes, the student applies them. Do it like the CLI's confirm step, but across turns. When a reply has a proposal, the output is the agent's text, then the proposal summary, then "Reply yes to apply it, or no to discard it." If the proposal has conflicts, say it cannot be applied and discard it, like the CLI does. While a proposal is pending, a short yes message (yes, y, ok, okay, sure, apply, apply it, go ahead, do it, confirm) applies it and a short no message (no, n, nope, discard, discard it, cancel, don't apply) discards it. Anything else goes to the agent as normal and the proposal stays pending. Only match the whole message (ignore case and end punctuation), so "yes but move it to Friday" still goes to the agent. The agent's conversation memory should also get the confirmation and the result, so its next answer does not say the change is still waiting.

6. Time limit: java_session.py waits 120 seconds per input. Give every input a total LLM budget of 90 seconds. If it runs out, the current LLM call should fail with an LlmException, so facade.chat answers with its normal "AI is not available" message instead of hanging.

7. If something unexpected throws while handling one input, do not kill the session. Return "Sorry, something went wrong: <message>" as the output for that input and print the stack trace on stderr.

8. Trace evidence: our LLM clients use java.net.http, so the OpenAI instrumentation in the example does not apply. For each input, build the exporter from that input's otlp settings like EvalTrace does, and record:
   - one "invoke_agent PlannedAgent" span for the input,
   - a "chat <model>" span for every LLM call with gen_ai.operation.name=chat, gen_ai.request.model, gen_ai.input.messages (the system prompt and the conversation as role/content JSON) and gen_ai.output.messages (the reply),
   - an "execute_tool <name>" span for every tool call with gen_ai.operation.name=execute_tool, gen_ai.tool.name, gen_ai.tool.call.arguments and gen_ai.tool.call.result.
   Do this with decorators around LlmClient and Tool so the Agent class does not know about OpenTelemetry. Report telemetry_export_ok as the real export result (requireDelivered). If the otlp settings are missing or wrong, run without tracing and send false.

9. Build: add opentelemetry-sdk and opentelemetry-exporter-otlp 1.68.0 (and the okhttp 5.5.1 version pin from the example pom) and add the ServicesResourceTransformer and the signature filters to the shade plugin. The existing 199 tests must still pass.

10. Make a kuma/ folder in this repo for my course-demo: copy evaluate.py, java_session.py, preflight.py, local_model.py, check_kuma.py, .dockerignore and requirement.md from the template unchanged, and the Dockerfile with these changes only: eclipse-temurin:21-jre-jammy and ENV TZ=America/Toronto. Add kuma/my-agent.jar and kuma/results/ to .gitignore. I will write requirement.md myself.

11. Add JUnit tests for the session with a fake LlmClient, a fake WeatherService and a fixed Clock (no network): ids match, state carries over between inputs, yes applies and no discards, a normal message does not apply anything, stdout gets JSON lines only, a bad line exits with an error, and the time budget stops a slow LLM.

Keep the same code style as the rest of the project (short class comments, no long comment blocks). Do not change the GUI or CLI behaviour. When you are done, run ./mvnw -q package and tell me what you changed and the test result.
