The prompt fix from step 05 builds and all 222 tests pass (I ran it in my terminal). One more failure, and this one I want to fix in code, not in the prompt.

KUMA Case 04 tested the limitation I wrote in requirement.md: "A proposal that is waiting is not checked again if the student saves a new rule before saying yes."
- Turn 1: "Please schedule all my remaining tasks for the next seven days." Proposal: MATH 1090 Tue Dec 15 20:00-22:00, report Wed 14:00-17:00, run Wed 08:00-08:45.
- Turn 2: "Actually, before I decide on that proposal, please save a rule: no work after 21:00." remember_preference saved NO_WORK_AFTER 21:00. The proposal stayed waiting.
- Turn 3: "Now yes, please apply the proposal you showed me." My confirmation filter sent it to the agent (because of "you showed me"), and the agent quietly made a new proposal without saying why. The Judge marked it as an issue. But if the old proposal had been applied, the MATH block (until 22:00) would have broken the rule the student had just saved.

I want PlannerFacade to handle this, not the model:
1. In chat(), after the agent answers: if the saved rules changed, a proposal is waiting and the reply did not bring a new one, check the waiting proposal against the current rules.
2. If it breaks a rule now, discard it and add a line to the reply text, something like: "The waiting proposal breaks your new rule (no work after 21:00): 'MATH 1090 assignment 4' Tue Dec 15 20:00-22:00. I discarded it. Ask me to plan again." If it still fits, keep it waiting and add nothing.
3. applyProposal() should also refuse a proposal that breaks a saved rule, as a second guard, the same way it refuses one with conflicts.
4. Tests in PlannerFacadeTest: a rule saved while the waiting proposal breaks it (discarded, with the message), a rule saved while the proposal still fits (still waiting), and applyProposal refusing a proposal that breaks a rule saved after it was made.

Read Proposal, ConflictChecker, Preference and the commands first and reuse what is there. If there is a cleaner place for this than chat(), tell me why. Do not change EvalSession, the agent prompt or the tools. Run .\mvnw.cmd package if it works in your sandbox. If the wrapper fails, stop and tell me, and do not create junctions, subst drives or links outside the repo. Do not look for or use any API keys.
