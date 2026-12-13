<cflock name="live-lock" type="exclusive" timeout="5"><cfset x = 1></cflock>
<cflock scope="application" type="readonly" timeout="5"><cfset y = 1></cflock>
<cfoutput>done</cfoutput>
