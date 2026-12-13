<!--- nothing listens on the port, so the connection is refused: the failure happens in the spooler, not in the request --->
<cfmail to="to-live@example.test" from="from-live@example.test" subject="live-mail-subject" server="mailtrap" port="9" spoolenable="true">live-mail-body</cfmail>
<cfoutput>queued</cfoutput>
