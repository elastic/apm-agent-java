<cfhttp url="http://apm-server:8080/echo" method="get" result="r" timeout="10"></cfhttp>
<cfoutput>#r.statusCode#</cfoutput>
