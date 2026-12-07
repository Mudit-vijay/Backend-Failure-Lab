"""Export public starter assets using the worker's validated YAML contract, never reference solutions."""
import argparse
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]


def catalog():
    jar = ROOT / "worker/target/bfl-worker.jar"
    if not jar.is_file():
        raise RuntimeError("Build the worker JAR before exporting/checking the catalog")
    result = subprocess.run(["java", "--class-path", str(jar), str(ROOT / "scripts/ExportLabCatalog.java"),
                             str(ROOT / "labs/spring-idempotency/v1")], check=True, capture_output=True,
                            text=True, encoding="utf-8", timeout=60)
    data = json.loads(result.stdout)
    data.update(title="The duplicate order", topic="Idempotency", difficulty="Intermediate", duration="30–45 min",
                language="Java 21", framework="Spring Boot", number="01",
                summary="One click. Two orders. Fix an API that treats retries as new requests.",
                description="A slow connection causes a customer to retry checkout. The API creates another order instead of returning the original. Repair the business logic so retries, conflicts and concurrent requests behave correctly.",
                hints=["Follow POST /orders from the controller into the service and store.",
                       "Check what happens when a key already exists, and when its payload changes.",
                       "A lookup followed by an insert is not automatically safe under concurrent requests."],
                requirements=[
                    {"id":"create_order","title":"Create a valid order","detail":"A valid request returns an order UUID."},
                    {"id":"replay_same_key","title":"Replay the original response","detail":"The same key and payload return the original order."},
                    {"id":"conflict_without_mutation","title":"Reject conflicting payloads","detail":"Reusing a key with different data returns HTTP 409 without replacing the original."},
                    {"id":"original_after_conflict","title":"Preserve the first order","detail":"The original request still returns its original order after a conflict."},
                    {"id":"independent_keys","title":"Keep independent requests independent","detail":"Different keys create different orders."},
                    {"id":"concurrent_retries","title":"Handle simultaneous retries","detail":"Sixteen requests with the same key create exactly one order."},
                    {"id":"invalid_input_no_write","title":"Reject invalid input safely","detail":"Missing or blank keys, empty items and nonpositive quantities return HTTP 400 without writing state."},
                ])
    return json.dumps(data, indent=2, ensure_ascii=False) + "\n"


def publish(check=False):
    text = catalog()
    paths = [ROOT / "frontend/src/catalog/starter.json",
             ROOT / "middleware/src/main/resources/catalog/spring-idempotency-v1.json"]
    for path in paths:
        if check:
            if not path.is_file() or path.read_text(encoding="utf-8") != text:
                raise RuntimeError("Catalog is stale: " + str(path) + "; inspect/version policy changes before exporting")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8", newline="\n")
    print("PASS: public starter catalog matches the worker contract" if check else "Exported public starter assets; no solution/grader files included")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(); parser.add_argument("--check", action="store_true")
    publish(parser.parse_args().check)
