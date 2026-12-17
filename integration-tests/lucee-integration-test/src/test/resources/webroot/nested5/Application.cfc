component {
    this.name = "nested5";

    // before Lucee 6.0 only the underscore function exists; the internalRequest runs while the span of this hook is active
    function onRequestStart() {
        request.r = _internalRequest("/ok.cfm", "GET");
    }
}
