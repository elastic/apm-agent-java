<cftry><cfthrow message="live-handled"><cfcatch><cfoutput>caught</cfoutput></cfcatch></cftry>
<cftry><cfset fileRead(expandPath("./does-not-exist.txt"))><cfcatch></cfcatch></cftry>
