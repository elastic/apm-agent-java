<cfset sb = createObject("java", "java.lang.StringBuilder").init("a")>
<cfset sb.append("b")>
<cfset d = duplicate({a = [1, 2, 3], b = {c = 1}})>
<cfoutput>#sb.toString()#</cfoutput>
