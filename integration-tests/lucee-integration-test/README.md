Runs the agent in the official [`lucee/lucee`](https://hub.docker.com/r/lucee/lucee) docker images, one test class per supported
Lucee line (5.3, 5.4, 6.0, 6.1, 6.2, 7.0, 7.1 and 8.0), and checks what it reports to a mock APM server.

The pages of `src/test/resources/webroot` are requested, and the tests check the transactions, spans and errors of each of them:
locks, `cfhttp` (with trace context propagation), `cfexecute`, `internalRequest`, error capture (uncaught errors are reported once,
`cfabort` and `cflocation` are not), and `cfmail` (the submission in the request, the delivery by the spooler as a transaction of the
same trace, and the failure of a delivery). Mails are received by a [Mailpit](https://mailpit.axllent.org) container.

Requires docker, and the agent to be built first (`./mvnw package -DskipTests -pl elastic-apm-agent -am`). Run one line with
`./mvnw verify -pl integration-tests/lucee-integration-test -Dit.test=Lucee71IT -Dskip.integration.test=false`.

The unit tests of the plugin, which check that every instrumentation still matches the Lucee classes, are in
`apm-agent-plugins/apm-lucee-plugin` (`run-version-matrix.sh`).
