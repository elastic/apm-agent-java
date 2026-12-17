<!--- queued by the spooler (the default): the request only submits the mail --->
<cfmail to="to-live@example.test" from="from-live@example.test" subject="live-mail-subject" server="mailtrap" port="1025" spoolenable="true">live-mail-body</cfmail>
<cfoutput>queued</cfoutput>
