"""Replays a suite through AskDB's eval session on the host (no Docker, no KUMA), printing agent events.

Usage (from the repository root, after .\\mvnw.cmd package -DskipTests):
    python kuma\\replay_host.py kuma\\suites\\retest-d9c607.json
Uses the same limits as the container image; traces are not exported.
"""

import json
import os
import subprocess
import sys
import time

ENV = {"ASKDB_POLICY": "local_only", "OLLAMA_URL": "http://localhost:11434", "OLLAMA_MODEL": "qwen2.5-coder:7b",
       "ASKDB_MAX_STEPS": "5", "ASKDB_MAX_REPAIRS": "2", "ASKDB_LLM_TIMEOUT_S": "60",
       "ASKDB_EVAL_DEADLINE_S": "105", "ASKDB_EVAL_LOG": "1", "ASKDB_HOME": os.path.abspath("target/replay-home")}


def main() -> None:
    inputs = json.load(open(sys.argv[1], encoding="utf-8"))["inputs"]
    proc = subprocess.Popen(["java", "-jar", "target/askdb.jar", "--eval-session"], stdin=subprocess.PIPE,
                            stdout=subprocess.PIPE, text=True, encoding="utf-8", env={**os.environ, **ENV})
    for n, text in enumerate(inputs, start=1):
        start = time.monotonic()
        proc.stdin.write(json.dumps({"id": f"step-{n}", "input": text}) + "\n")
        proc.stdin.flush()
        reply = json.loads(proc.stdout.readline())
        print(f"--- step {n}: {time.monotonic() - start:.1f} s\n{reply.get('output')}\n", flush=True)
    proc.stdin.close()
    proc.wait()


if __name__ == "__main__":
    main()
