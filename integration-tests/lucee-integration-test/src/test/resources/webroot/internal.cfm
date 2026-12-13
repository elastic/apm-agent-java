<cfset r = internalRequest("/ok.cfm", "GET")>
<cfoutput>#r.status#</cfoutput>
