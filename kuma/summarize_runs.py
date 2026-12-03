"""List official KUMA runs in kuma/results: group, Case steps, Judge verdicts, and failure support IDs.

Usage (from the repository root): python kuma\\summarize_runs.py [--brief]
Each evaluate-*.log is matched to the Case created after it started. No evidence bodies are printed.
"""

import json
import re
import sys
from datetime import datetime
from pathlib import Path

RESULTS = Path(__file__).parent / "results"


def log_for(case_file: Path, logs: list[tuple[float, Path]]) -> Path | None:
    started = [log for t, log in logs if t <= case_file.stat().st_mtime]
    return started[-1] if started else None


def print_outputs(run_id: str) -> None:
    """AskDB's reply, agent time and executed tool calls for each step, from the saved submissions."""
    for sub in sorted((RESULTS / ".kuma" / "runs" / run_id / "submissions").glob("step-*.json")):
        data = json.loads(sub.read_text(encoding="utf-8"))
        spans = data["extensions"].get("trace_evidence", {}).get("spans", [])
        root = next((s for s in spans if s["parent_span_id"] is None), None)
        seconds = f"{root['duration_nano'] / 1e9:.1f}s" if root else "no trace"
        print(f"   <{data['input_id']}> {data['status']}, {seconds}, {len(spans)} spans")
        for line in (data.get("output") or data.get("error") or "").splitlines():
            print(f"      | {line}")
        for s in spans:
            attrs = s["attributes"]
            if attrs.get("gen_ai.operation.name") == "execute_tool" and attrs.get("gen_ai.tool.name") == "run_query":
                result = attrs.get("gen_ai.tool.call.result", {})
                print(f"      tool run_query {json.dumps(attrs.get('gen_ai.tool.call.arguments'))} -> "
                      f"ok={result.get('ok')}: {' '.join(str(result.get('content')).split())[:200]}")


def main() -> None:
    brief = "--brief" in sys.argv
    logs = sorted((datetime.strptime(p.stem[len("evaluate-"):], "%Y%m%d-%H%M%S").timestamp(), p)
                  for p in RESULTS.glob("evaluate-*.log"))
    cases = sorted(RESULTS.glob("run_*-case.json"), key=lambda p: p.stat().st_mtime)
    for n, case_file in enumerate(cases, start=1):
        run_id = case_file.name[: -len("-case.json")]
        artifact = json.loads(case_file.read_text(encoding="utf-8"))
        case, group = artifact["case"], artifact["integrity"]["executed_strategy_group"]
        print(f"== {n:02d} {run_id}")
        print(f"   group {group['strategy_group_id']} v{group['strategy_group_version']}, strategy "
              f"{case['strategy_id']} v{case['strategy_version']}, {len(case['steps'])} steps: {case['title']}")
        if not brief:
            for step in case["steps"]:
                print(f"   [{step['step_id']}] " + " ".join(step["prompt"].split())[:400])
        if "--outputs" in sys.argv:
            print_outputs(run_id)
        report_file = RESULTS / f"{run_id}.json"
        if report_file.exists():
            report = json.loads(report_file.read_text(encoding="utf-8"))
            verdicts = ", ".join(f"{s['step_id']}={s['verdict']}" for s in report["extensions"]["step_results"])
            print(f"   JUDGE {report['status']} ({report.get('confidence')}): {verdicts}")
            if not brief:
                for issue in report["issues"]:
                    print(f"     - {issue['severity']}: {issue['message']}")
                for gap in report["evidence_gaps"]:
                    print(f"     - evidence gap: {json.dumps(gap)[:300]}")
            continue
        log = log_for(case_file, logs)
        raw = log.read_bytes() if log else b""
        text = raw.decode("utf-16" if raw[:2] in (b"\xff\xfe", b"\xfe\xff") else "utf-8", errors="replace")
        m = re.search(r"(\w+Error): (.*?Support ID:\s*\w+)", text, re.S)
        reason = f"{m.group(1)}: {' '.join(m.group(2).split())}" if m else "unknown"
        print(f"   NO REPORT ({log.name if log else 'no log'}): {reason}")


if __name__ == "__main__":
    main()
