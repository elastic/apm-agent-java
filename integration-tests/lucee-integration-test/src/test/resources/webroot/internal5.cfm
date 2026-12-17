<!--- before Lucee 6.0 only the internal function exists, with an underscore, and it is what the code of the apps calls --->
<cfset r = _internalRequest("/ok.cfm", "GET")>
<cfoutput>#r.status#</cfoutput>
