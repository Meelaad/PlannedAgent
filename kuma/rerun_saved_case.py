"""Run a saved official Case again (no new generation) after a service error, then judge it."""

import json
import sys
from pathlib import Path

from kuma import create_run, to_json
from kuma.otlp import OtlpTraceReceiver

from evaluate import check_trace
from java_session import JavaSession


def main(case_file):
    results = Path("/results")
    with OtlpTraceReceiver() as receiver:
        run = create_run(
            repo_path="/workspace",
            storage_path=results,
            case_path=case_file,
            track_files=True,
            upload_diff=False,
            save_local=True,
            trace_evidence=receiver.capture,
        )
        try:
            print("Saved Case:", case_file, "-> new run", run.run_id)
            run.save_case(run.run_id + "-case.json")
            with JavaSession() as agent:
                while (case_input := run.get_input(full=True)) is not None:
                    with receiver.step() as settings:
                        output = agent.ask(case_input.payload, settings)
                    run.submit(output)
            report = to_json(run.report)
            path = results / (report["run_id"] + ".json")
            path.write_text(json.dumps(report, indent=2), encoding="utf-8")
            print("Report:", path.name)
            for item in run.history:
                check_trace(item)
            print("Run state:", run.state)
            print("Status:", report["status"])
            print("Issues:", len(report["issues"]))
            print("Evidence gaps:", len(report["evidence_gaps"]))
            print("Runtime warnings:", run.runtime_warnings)
        finally:
            if run.state in {"ready", "input_delivered"}:
                run.cancel()


if __name__ == "__main__":
    main(sys.argv[1])
