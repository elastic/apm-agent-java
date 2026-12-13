<!--- queued by the spooler (the default): the request only submits the mail --->
<cfmail to="to-live@example.test" from="from-live@example.test" subject="live-mail-subject" server="127.0.0.1" port="2525" spoolenable="true">live-mail-body</cfmail>
<cfoutput>queued</cfoutput>
