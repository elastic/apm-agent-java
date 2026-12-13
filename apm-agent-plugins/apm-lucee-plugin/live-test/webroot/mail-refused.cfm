<!--- the mail trap refuses this recipient: the failure happens in the spooler, not in the request --->
<cfmail to="refuse-live@example.test" from="from-live@example.test" subject="live-mail-subject" server="127.0.0.1" port="2525" spoolenable="true">live-mail-body</cfmail>
<cfoutput>queued</cfoutput>
