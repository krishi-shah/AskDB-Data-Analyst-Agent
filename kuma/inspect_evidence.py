"""Summarise saved KUMA step evidence: per span, its operation and model/tool content statuses.

Usage (from the repository root, with the KUMA venv):
    kuma\\.venv-kuma\\Scripts\\python kuma\\inspect_evidence.py [results_dir] [--latest N]
Prints no message bodies, only names, statuses and the submitted output's first line.
"""

import json
import sys
from pathlib import Path


def summarise(step_file: Path) -> None:
    data = json.loads(step_file.read_text(encoding="utf-8"))
    submission = data.get("submission", data)
    trace = submission.get("extensions", {}).get("trace_evidence", {})
    output = str(submission.get("output", submission.get("agent_output", "")))
    print(f"== {step_file.parent.name}/{step_file.name}")
    print("   output:", output.splitlines()[0] if output else "(none)")
    print("   capture:", trace.get("capture_status"), "reasons:", trace.get("reasons", []))
    for span in trace.get("spans", []):
        attrs = span.get("attributes", {})
        op = attrs.get("gen_ai.operation.name", "?")
        detail = ""
        if "model_content" in span:
            mc = span["model_content"]
            detail = f"model input={mc['input']['status']} output={mc['output']['status']}"
        if "tool_content_status" in span:
            tc = span["tool_content_status"]
            detail = f"tool {attrs.get('gen_ai.tool.name')} args={tc.get('arguments')} result={tc.get('result')}"
        print(f"   - {op:<13} {span.get('name', '')[:40]:<40} {detail}")


def main() -> None:
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    root = Path(args[0]) if args else Path(__file__).parent / "results"
    latest = int(sys.argv[sys.argv.index("--latest") + 1]) if "--latest" in sys.argv else 2
    steps = sorted((root / ".kuma" / "runs").rglob("step-*.json"), key=lambda p: p.stat().st_mtime)
    for step in steps[-latest:]:
        summarise(step)


if __name__ == "__main__":
    main()
