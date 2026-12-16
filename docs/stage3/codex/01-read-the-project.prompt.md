This repo is my EECS 3311 project, PlannedAgent (my Stage 2 Java agent). For Stage 3 I have to run it with the KUMA evaluation template, which is extracted at C:\Users\<me>\IdeaProjects\KUMA-Java\course-demo (start with READ-ME-FIRST.txt, then java-example/, java_session.py, evaluate.py, preflight.py, Dockerfile and requirement.md).

Do not change any files yet. Read both and explain:

1. The real agent entry point: where a user message goes in and where the answer comes out.
2. Where the session state lives (conversation memory, tasks and schedule, the pending proposal, preferences) and what would be lost if a new object was created for every input.
3. How the model is configured (provider, model name, environment variables, timeouts) and what that means inside the Docker image.
4. The build command, and what the jar's main class does right now with and without arguments.
5. What has to change so that java -jar my-agent.jar --eval-session works with java_session.py. List the risks you see, for example stdout use, the 120 second limit per input, the apply/discard confirmation step, time zone, and where the data file is saved.

Keep it short and give file paths.
