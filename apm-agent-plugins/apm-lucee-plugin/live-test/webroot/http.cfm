<cfhttp url="http://127.0.0.1:#url.mockPort#/echo" method="get" result="r" timeout="10"></cfhttp>
<cfoutput>#r.statusCode#</cfoutput>
