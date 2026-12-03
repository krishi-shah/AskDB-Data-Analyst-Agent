"""Turns saved official KUMA Cases into local preflight suites, so fixes can be retested without new credit.

Usage (from the repository root): python kuma\\case_to_suite.py <run_id> [<run_id> ...]
Writes kuma/suites/retest-<last 6 of run id>.json with the Case's exact step prompts, in order.
"""

import json
import sys
from pathlib import Path

KUMA = Path(__file__).parent


def main() -> None:
    for run_id in sys.argv[1:]:
        artifact = json.loads((KUMA / "results" / f"{run_id}-case.json").read_text(encoding="utf-8"))
        case = artifact["case"]
        suite = {
            "name": f"retest-{run_id[-6:]}",
            "purpose": f"Local retest of official Case {run_id} ({case['title']}); not an official KUMA run.",
            "inputs": [step["prompt"] for step in case["steps"]],
        }
        out = KUMA / "suites" / f"retest-{run_id[-6:]}.json"
        out.write_text(json.dumps(suite, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(out)


if __name__ == "__main__":
    main()
