# Lucee plugin

Instruments the [Lucee](https://www.lucee.org) CFML server, from 5.3 to 8.0, with one agent build. Lucee 7.1 and later ship the mail
and a few other features as extensions, and the instrumentations match both the core classes and the extension ones.

## What is reported

| What | Reported as | Group |
|---|---|---|
| Incoming request | transaction (through the servlet plugin) | |
| `internalRequest()` / `_internalRequest()` | transaction of the trace of the caller | `internal-request` |
| `cfhttp`, HTTP file access | `external/http` span, trace headers propagated | `http-client`, `lucee-cfhttp` |
| `cfexecute` | `process` span (action `execute`) named after the program, arguments are not reported | `execute` |
| `cflock` | `lock-exclusive` / `lock-shared` span | `lock` |
| `cfmail` | `app/mailer` submission span in the request, then one `scheduled` transaction per delivery attempt of the spooler (same trace), with an `app/mailer` span for the SMTP send. Recipients, subject and body are never reported | `mail` |
| Spreadsheet writes | `app/internal` span, action `spreadsheet-write` | `spreadsheet` |
| Uncaught errors | error, reported once, at `ApplicationListener.onError` | `error` |
| Datasource transactions and connection acquisition | span | `transaction`, `get-connection` |
| Application listener hooks | `app/handler` span | `application` |
| Template compilation | span | `compilation` |
| Resources (file system, S3, ...) | `app/resource` span | `resource` |
| `createObject()`, Java method calls | span | `createobject`, `java-call` |
| `duplicate()` | span | `duplicate` |
| Image tag | span | `image` |

Errors that are expected are not reported: `cfabort`, `cflocation` and `cfcontent` (`lucee.runtime.exp.Abort`), and the missing files of
`cfclasses`. The agent's `ignore_exceptions` applies.

Queries are left to the JDBC plugin, and templates and components are not reported as spans of their own.

## Turning instrumentations off

All the groups above belong to the `lucee` group too. They can be disabled one by one with
[`disable_instrumentations`](../../docs/reference/config-core.md#config-disable-instrumentations), or all together with `lucee`:

```
elastic.apm.disable_instrumentations=resource,java-call,createobject,duplicate
```

The ones to look at first are `resource`, `java-call`, `createobject` and `duplicate`. They do not cost much per call, but a page that
loops over files, Java objects or structs creates a span for each of them. As a transaction keeps `transaction_max_spans` spans (500 by
default), they can push out the spans that tell more, like `cfhttp`, `cflock` or `cfmail`. Disable them, or raise
`transaction_max_spans`, on the pages where this happens.

## Tests

- `src/test`: unit tests, and `LuceeVersionMatrixTest`, which loads the real Lucee jar of a line and asserts that every instrumentation
  matches a method of it, so that a Lucee change that breaks a matcher is found by the tests and not in production.
  The default line is 7.1 (Java 17). Select another one with a profile, `./mvnw test -pl apm-agent-plugins/apm-lucee-plugin -Plucee-6.2`,
  or run all of them with `./run-version-matrix.sh`. The `lucee-8.0` tests need Java 21.
- [`integration-tests/lucee-integration-test`](../../integration-tests/lucee-integration-test): the agent in the official Lucee docker
  images, one test class per line from 5.3 to 8.0.

## Notes on the implementation

- A matcher names the exact Lucee classes and signatures, never a broad hierarchy, so unsupported versions are not instrumented by accident.
- `cfhttp`: the tag is matched through its super type, and the HTTP engine of the HTTP file access separately.
- `cflock`: the span starts where the thread may wait for the lock, so its duration is the wait plus the time the lock is held.
- `cfmail`: Lucee persists the queued mail and the spooler reads back a copy, so the object that was queued is not the one that is sent.
  The trace context is therefore kept by the id of the spooler task, and the delivery transaction continues from it.
