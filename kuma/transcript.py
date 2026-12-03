"""Write a readable transcript of the latest preflight run of a suite: input, reply, and tool calls.

Usage (from the repository root): python kuma\\transcript.py kuma\\suites\\accuracy.json [out.md]
The run is the newest one under kuma/results/.kuma/runs. Model prompts are not copied, only tool calls.
"""

import json
import sys
from pathlib import Path

STATUSES = ("ANSWERED", "NO_DATA", "REFUSED", "FAILED", "NEEDS_CLARIFICATION")


def latest_run(root: Path) -> Path:
    runs = [p for p in (root / ".kuma" / "runs").iterdir() if (p / "submissions").is_dir()]
    return max(runs, key=lambda p: p.stat().st_mtime)


def main() -> None:
    suite_path = Path(sys.argv[1])
    suite = json.loads(suite_path.read_text(encoding="utf-8"))
    root = Path(__file__).parent / "results"
    run = latest_run(root)
    steps = sorted((run / "submissions").glob("step-*.json"))
    out = Path(sys.argv[2]) if len(sys.argv) > 2 else root / f"transcript-{suite['name']}.md"

    lines = [f"# Preflight transcript: {suite['name']}", "", suite.get("purpose", ""), "",
             f"Run: `{run.name}`, {len(steps)} of {len(suite['inputs'])} Inputs", ""]
    format_ok = 0
    for i, step in enumerate(steps):
        data = json.loads(step.read_text(encoding="utf-8"))
        output = data.get("output") or ""
        first = output.splitlines()[0] if output else ""
        format_ok += first.startswith("Status: ") and first[8:] in STATUSES
        trace = data.get("extensions", {}).get("trace_evidence", {})
        spans = trace.get("spans", [])
        start = min((int(s["start_time_unix_nano"]) for s in spans), default=0)
        end = max((int(s["end_time_unix_nano"]) for s in spans), default=0)
        models = sum(1 for s in spans if s.get("attributes", {}).get("gen_ai.operation.name") == "chat")
        question = suite["inputs"][i] if i < len(suite["inputs"]) else data.get("input_id")
        lines += [f"## {i + 1}. {question}", "",
                  f"Spans: {len(spans)} ({models} model calls), capture `{trace.get('reasons') or 'complete'}`, "
                  f"agent time {(end - start) / 1e9:.1f} s", "", "```text", output, "```", ""]
        for s in spans:
            attrs = s.get("attributes", {})
            if attrs.get("gen_ai.operation.name") != "execute_tool":
                continue
            result = str(attrs.get("gen_ai.tool.call.result", ""))
            ok = "'ok': True" in result or '"ok": true' in result
            lines.append(f"- tool `{attrs.get('gen_ai.tool.name')}` {'ok' if ok else 'FAILED'}: "
                         f"`{str(attrs.get('gen_ai.tool.call.arguments', ''))[:300]}`")
        lines.append("")
    lines.insert(5, f"Replies with a valid status line (BT-28): {format_ok}/{len(steps)}")
    lines.insert(6, "")
    out.write_text("\n".join(lines), encoding="utf-8")
    print(f"Wrote {out}")


if __name__ == "__main__":
    main()
