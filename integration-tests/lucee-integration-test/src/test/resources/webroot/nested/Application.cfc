component {
    this.name = "nested";

    // the internalRequest runs while the span of this hook is active
    function onRequestStart() {
        request.r = internalRequest("/ok.cfm", "GET");
    }
}
