component {
    this.name = "apmlive";
    this.sessionManagement = false;

    boolean function onRequestStart(string target) {
        return true;
    }

    // handles the error, so the page answers normally: it must be reported all the same
    void function onError(any exception, string eventName) {
        writeOutput("handled by onError: " & exception.message);
    }
}
