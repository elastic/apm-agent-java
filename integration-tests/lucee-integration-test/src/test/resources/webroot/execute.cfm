<cfexecute name="echo" arguments="live-secret-argument" variable="o" timeout="10"></cfexecute>
<cfoutput>#trim(o)#</cfoutput>
