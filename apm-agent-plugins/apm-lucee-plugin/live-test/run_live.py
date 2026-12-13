#!/usr/bin/env python3
"""
Runs the agent inside real Lucee servers, started with CommandBox, and checks what it reports.

  run_live.py --agent /path/to/elastic-apm-agent.jar [--versions 5.3.12 7.0.0 ...] [--keep]

For every version: a server is started on the `webroot` directory with the agent attached, every scenario page is
requested, and the transaction, spans and errors received by `mock_apm.py` are checked.
LIVE_AGENT_LOG_LEVEL=DEBUG makes the agent log what it instruments (the log is kept with --keep).
Needs: CommandBox (`box`), python3, and a JVM for each Lucee line (see JAVA_HOMES).
"""
import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
MOCK_PORT = 8200
MAILTRAP_SMTP_PORT = 2525
MAILTRAP_CONTROL_PORT = 2526
BASE_PORT = 8510

# Lucee 8 needs Java 21, Lucee 7 Java 17 or later, the lines before are fine (and closer to production) on Java 11
JAVA_HOMES = {"5": "/usr/lib/jvm/java-11-openjdk-amd64", "6": "/usr/lib/jvm/java-11-openjdk-amd64",
              "7": "/usr/lib/jvm/java-17-openjdk-amd64", "8": "/usr/lib/jvm/java-21-openjdk-amd64"}


def http(url, method="GET", follow=False, timeout=60):
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *a, **k):
            return None
    opener = urllib.request.build_opener(*([] if follow else [NoRedirect]))
    try:
        with opener.open(urllib.request.Request(url, method=method, data=b"" if method == "POST" else None), timeout=timeout) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")


def mock(path, method="GET"):
    return http("http://127.0.0.1:%d%s" % (MOCK_PORT, path), method)


def normalize(span):
    """The agent sends the type as one string, "type.subtype.action", unless subtype and action are given apart."""
    if "subtype" not in span and "action" not in span and "." in span.get("type", ""):
        parts = span["type"].split(".", 2)
        span = dict(span, type=parts[0], subtype=parts[1], action=parts[2] if len(parts) > 2 else None)
    return span


class Scenario:
    """What the mock APM server received for one request."""

    def __init__(self, path, tx, events):
        self.path, self.tx, self.events = path, tx, events
        tid = tx["id"] if tx else None
        self.spans = [normalize(e["span"]) for e in events if "span" in e and e["span"].get("transaction_id") == tid]
        self.errors = [e["error"] for e in events if "error" in e and e["error"].get("transaction_id") == tid]
        self.echoes = [e["echo"] for e in events if "echo" in e]

    def span(self, name_part=None, action=None, type_=None):
        return [s for s in self.spans
                if (name_part is None or name_part in s.get("name", ""))
                and (action is None or s.get("action") == action)
                and (type_ is None or s.get("type") == type_)]

    def dump(self):
        return json.dumps(self.events)


def run_page(path, wait_for_tx=True):
    mock("/_reset", "POST")
    status, body = http("http://127.0.0.1:%d%s" % (run_page.port, path))
    tx, events = None, []
    deadline = time.time() + 20
    pathname = path.split("?")[0]
    while time.time() < deadline:
        _, raw = mock("/_events")
        events = json.loads(raw)
        txs = [e["transaction"] for e in events if "transaction" in e
               and e["transaction"].get("context", {}).get("request", {}).get("url", {}).get("pathname") == pathname]
        if txs:
            tx = txs[-1]
            time.sleep(2.5)   # spans and errors are sent in the same or the next flush
            _, raw = mock("/_events")
            events = json.loads(raw)
            break
        time.sleep(0.5)
    sc = Scenario(path, tx, events)
    sc.status, sc.body = status, body
    return sc


def names(sc):
    return [(s["name"], s.get("type"), s.get("subtype"), s.get("action")) for s in sc.spans]


# ---------------------------------------------------------------------------------------------- the checks

def check(results, name, ok, detail=""):
    results.append((name, bool(ok), detail))


def trap(path="/messages", method="GET"):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (MAILTRAP_CONTROL_PORT, path), method=method)
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read())


def spooler_transaction(trace_id, seconds=60):
    """The transaction of the first delivery attempt of the mail submitted in the trace, with its spans and errors."""
    deadline = time.time() + seconds
    while time.time() < deadline:
        _, raw = mock("/_events")
        events = json.loads(raw)
        txs = [e["transaction"] for e in events if "transaction" in e
               and e["transaction"].get("name") == "Lucee mail spooler" and e["transaction"].get("trace_id") == trace_id]
        if txs:
            time.sleep(2.5)
            _, raw = mock("/_events")
            events = json.loads(raw)
            tx = [e["transaction"] for e in events if "transaction" in e
                  and e["transaction"].get("name") == "Lucee mail spooler" and e["transaction"].get("trace_id") == trace_id][0]
            spans = [normalize(e["span"]) for e in events if "span" in e and e["span"].get("transaction_id") == tx["id"]]
            errors = [e["error"] for e in events if "error" in e and e["error"].get("transaction_id") == tx["id"]]
            return tx, spans, errors, events
        time.sleep(1)
    return None, [], [], events


def mail_scenarios(r):
    """cfmail: the submission in the request, the delivery by the spooler as a transaction of the same trace."""
    trap("/reset", "POST")
    sc = run_page("/mail.cfm")
    submit = sc.span(action="submit")
    check(r, "cfmail: submission span in the request", sc.tx and submit and submit[0]["name"] == "cfmail", names(sc))
    tx, spans, errors, events = spooler_transaction(sc.tx["trace_id"]) if sc.tx else (None, [], [], [])
    check(r, "cfmail: the spooler delivery is a transaction", tx and tx.get("type") == "scheduled", tx and tx.get("type"))
    check(r, "cfmail: the delivery continues the trace of the submission",
          tx and submit and tx.get("parent_id") == submit[0]["id"], tx and (tx.get("parent_id"), submit and submit[0]["id"]))
    check(r, "cfmail: the delivery succeeded, no error", tx and tx.get("outcome") == "success" and not errors,
          tx and (tx.get("outcome"), [e.get("exception", {}).get("message") for e in errors]))
    smtp = [s for s in spans if s.get("subtype") == "mailer" and s.get("action") == "send"]
    check(r, "cfmail: SMTP span of the delivery, with the server", smtp and "127.0.0.1" in json.dumps(smtp[0]),
          [{k: v for k, v in s.items() if k in ("name", "type", "subtype", "action", "context")} for s in spans])
    got = trap()
    check(r, "cfmail: the mail reached the mail trap", len(got) == 1 and got[0]["subject"] == "live-mail-subject", got)
    dump = json.dumps(events)
    check(r, "cfmail: recipient, subject and body are not reported",
          not any(x in dump for x in ("to-live@example.test", "live-mail-subject", "live-mail-body")))

    trap("/reset", "POST")
    sc = run_page("/mail-refused.cfm")
    check(r, "cfmail refused: the request itself is fine", sc.status == 200 and sc.tx and not sc.errors, (sc.status, [e.get("exception", {}).get("message") for e in sc.errors]))
    tx, spans, errors, _ = spooler_transaction(sc.tx["trace_id"]) if sc.tx else (None, [], [], [])
    check(r, "cfmail refused: the delivery transaction failed", tx and tx.get("outcome") == "failure", tx and tx.get("outcome"))
    check(r, "cfmail refused: the failure is reported on it", len(errors) >= 1, errors)
    check(r, "cfmail refused: nothing was delivered", trap() == [], trap())

    trap("/reset", "POST")
    sc = run_page("/mail-sync.cfm")
    check(r, "cfmail synchronous: SMTP span under the request, no transaction of its own",
          sc.span(action="submit") and [s for s in sc.spans if s.get("subtype") == "mailer" and s.get("action") == "send"] and not sc.errors, names(sc))
    check(r, "cfmail synchronous: delivered", len(trap()) == 1, trap())


def scenarios(r, version):
    sc = run_page("/lock.cfm")
    check(r, "lock: transaction reported", sc.tx)
    check(r, "lock: exclusive named lock span", sc.span("CFLock named:live-lock", "lock-exclusive"), [s["name"] for s in sc.spans])
    check(r, "lock: shared scoped lock span", sc.span("CFLock scoped:application", "lock-shared"), [s["name"] for s in sc.spans])
    check(r, "lock: no error", not sc.errors)

    sc = run_page("/http.cfm?mockPort=%d" % MOCK_PORT)
    ext = sc.span(type_="external")
    check(r, "cfhttp: external/http span", ext and ext[0].get("subtype") == "http", [(s["name"], s.get("type")) for s in sc.spans])
    tp = [e["headers"].get("traceparent") for e in sc.echoes if "traceparent" in e["headers"]]
    check(r, "cfhttp: traceparent sent, in the trace of the request", tp and sc.tx and sc.tx["trace_id"] in tp[0], tp)
    check(r, "cfhttp: no error", not sc.errors)

    sc = run_page("/abort.cfm")
    check(r, "cfabort: transaction reported, no error", sc.tx and not sc.errors, [e.get("exception", {}).get("type") for e in sc.errors])
    sc = run_page("/location.cfm")
    check(r, "cflocation: no error", sc.tx and not sc.errors, [e.get("exception", {}).get("type") for e in sc.errors])

    for page, what in (("/error.cfm", "with onError"), ("/plain/error.cfm", "error page")):
        sc = run_page(page)
        msgs = [e.get("exception", {}).get("message") for e in sc.errors]
        check(r, "uncaught error (%s): reported once" % what, len(sc.errors) == 1 and "live-boom" in str(msgs), msgs)

    sc = run_page("/caught.cfm")
    check(r, "caught errors and a missing file: no error", sc.tx and not sc.errors,
          [e.get("exception", {}).get("message") for e in sc.errors])

    sc = run_page("/execute.cfm")
    ex = sc.span("Execute echo", "execute", "process")
    check(r, "cfexecute: span named after the program", ex, [s["name"] for s in sc.spans])
    check(r, "cfexecute: arguments are not reported", "live-secret-argument" not in sc.dump())

    sc = run_page("/java.cfm")
    check(r, "duplicate: span", sc.span(action="duplicate"), [(s["name"], s.get("action")) for s in sc.spans])
    check(r, "createObject / java call: span",
          [s for s in sc.spans if s.get("action") in ("createObject", "javaCall")],
          [(s["name"], s.get("action")) for s in sc.spans])

    # the public internalRequest() function exists since Lucee 6.0.0.161, before there is only _internalRequest()
    public = tuple(int(p) for p in version.split(".")[:2]) >= (6, 0)
    sc = run_page("/internal.cfm" if public else "/internal5.cfm")
    check(r, "%s: span" % ("internalRequest" if public else "_internalRequest"), sc.span(action="internalRequest"),
          (names(sc), sc.body[:160]))

    # at least one request had to compile its template
    sc = run_page("/ok.cfm")
    check(r, "request answered", sc.status == 200 and sc.tx)
    mail_scenarios(r)


# ---------------------------------------------------------------------------------------------- servers

def start_server(version, port, agent, workdir, java_home):
    log = os.path.join(workdir, "agent.log")
    jvm = " ".join([
        "-javaagent:%s" % agent,
        "-Delastic.apm.server_url=http://127.0.0.1:%d" % MOCK_PORT,
        "-Delastic.apm.service_name=lucee-live",
        "-Delastic.apm.api_request_time=1s",
        "-Delastic.apm.metrics_interval=0s",
        "-Delastic.apm.use_path_as_transaction_name=true",
        "-Delastic.apm.transaction_sample_rate=1.0",
        "-Delastic.apm.log_level=" + os.environ.get("LIVE_AGENT_LOG_LEVEL", "INFO"),
        "-Delastic.apm.log_file=%s" % log,
    ])
    conf = {"name": "apmlive-%s" % version, "openBrowser": False, "dockEnable": False,
            "app": {"cfengine": "lucee@%s" % version},
            "web": {"http": {"port": port}, "webroot": os.path.join(HERE, "webroot"), "rewrites": {"enable": False}},
            "fusionreactor": {"enable": False},   # CommandBox loads it by default, and it rewrites the classes under test
            "jvm": {"javaHome": java_home, "args": jvm, "heapSize": 768}}
    with open(os.path.join(workdir, "server.json"), "w") as f:
        json.dump(conf, f, indent=2)
    out = subprocess.run(["box", "server", "start"], cwd=workdir, capture_output=True, text=True, timeout=900)
    with open(os.path.join(workdir, "box-start.log"), "w") as f:
        f.write(out.stdout + out.stderr)
    return out.returncode == 0


def stop_server(workdir, version):
    subprocess.run(["box", "server", "stop", "--force"], cwd=workdir, capture_output=True, text=True, timeout=120)
    # do not leave the test servers registered in the CommandBox of whoever runs this
    subprocess.run(["box", "server", "forget", "--force", "apmlive-%s" % version], cwd=workdir, capture_output=True, text=True, timeout=120)


def wait_ready(port, seconds=240):
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            status, _ = http("http://127.0.0.1:%d/ok.cfm" % port, timeout=30)
            if status == 200:
                return True
        except Exception:
            pass
        time.sleep(2)
    return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--agent", required=True)
    ap.add_argument("--versions", nargs="*", default=["5.3.12", "5.4.4", "6.0.1", "6.2.3", "7.0.0"])
    ap.add_argument("--keep", action="store_true", help="keep the working directories (agent and server logs)")
    args = ap.parse_args()
    agent = os.path.abspath(args.agent)

    mock_proc = subprocess.Popen([sys.executable, os.path.join(HERE, "mock_apm.py"), str(MOCK_PORT)])
    mail_proc = subprocess.Popen([sys.executable, os.path.join(HERE, "mailtrap.py"), str(MAILTRAP_SMTP_PORT), str(MAILTRAP_CONTROL_PORT)])
    time.sleep(1)
    failed = False
    try:
        for i, version in enumerate(args.versions):
            port = BASE_PORT + i
            workdir = tempfile.mkdtemp(prefix="lucee-live-%s-" % version)
            java_home = JAVA_HOMES.get(version.split(".")[0], JAVA_HOMES["7"])
            print("\n=== Lucee %s on %s (port %d, %s)" % (version, os.path.basename(java_home), port, workdir), flush=True)
            results = []
            try:
                if not start_server(version, port, agent, workdir, java_home):
                    check(results, "server starts", False, open(os.path.join(workdir, "box-start.log")).read()[-600:])
                elif not wait_ready(port):
                    check(results, "server answers", False)
                else:
                    run_page.port = port
                    scenarios(results, version)
            except Exception as e:  # keep going with the next version
                check(results, "run", False, repr(e))
            finally:
                stop_server(workdir, version)
            for name, ok, detail in results:
                print("  %s  %s%s" % ("PASS" if ok else "FAIL", name, "" if ok else "   -> %s" % (detail,)), flush=True)
            failed |= any(not ok for _, ok, _ in results)
            if not args.keep and all(ok for _, ok, _ in results):
                shutil.rmtree(workdir, ignore_errors=True)
            else:
                print("  logs kept in", workdir)
    finally:
        mock_proc.terminate()
        mail_proc.terminate()
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
