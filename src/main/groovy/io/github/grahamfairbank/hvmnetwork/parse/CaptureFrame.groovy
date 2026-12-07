package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/**
 * Reads the one LLDP or CDP frame a short capture caught ({@code tcpdump -v} output, see HostCommands.captureLldp and
 * captureCdp) into a {@link Neighbor}. Null when no frame was caught.
 */
@CompileStatic
class CaptureFrame {

	static Neighbor parse(String text, String port) {
		List<String> lines = (text ?: '').readLines()
		int start = lines.findIndexOf { String l -> l =~ /^\S.*\b(LLDP|CDPv\d), / }
		if (start < 0) return null
		String head = lines[start]
		Neighbor n = new Neighbor(port: port, source: 'capture')
		List<String> body = []
		for (int i = start + 1; i < lines.size(); i++) {
			String l = lines[i]
			if (!(l.startsWith('\t') || l.startsWith(' '))) break
			body << l
		}
		if (head.contains('LLDP')) lldp(n, body) else cdp(n, body, head)
		return n
	}

	private static void lldp(Neighbor n, List<String> body) {
		n.protocol = 'LLDP'
		for (int i = 0; i < body.size(); i++) {
			String l = body[i].trim()
			String next = i + 1 < body.size() ? body[i + 1].trim() : ''
			if (l.startsWith('Chassis ID TLV')) n.chassisId = afterColon(next)
			else if (l.startsWith('Port ID TLV')) n.portId = afterColon(next)
			else if (l.startsWith('System Name TLV')) n.systemName = afterColon(l)
			else if (l.startsWith('Port Description TLV')) n.portDescription = afterColon(l)
			else if (l.startsWith('System Description TLV')) n.systemDescription = next ?: null
			else if (l.startsWith('Time to Live TLV')) { def m = l =~ /TTL (\d+)s/; if (m.find()) n.ttlSeconds = Integer.valueOf(m.group(1)) }
			else if (l.startsWith('Management Address length')) { String a = afterColon(l); if (a) n.mgmtAddresses << a }
			else if (l.startsWith('Enabled Capabilities')) {
				def m = l =~ /\[([^\]]*)\]/
				if (m.find()) n.capabilities = m.group(1).split(/,\s*/).findAll { String c -> c }.collect { String c -> c.trim() }
			}
		}
	}

	private static void cdp(Neighbor n, List<String> body, String head) {
		def v = head =~ /(CDPv\d)/
		n.protocol = v.find() ? v.group(1) : 'CDP'
		def ttl = head =~ /ttl: (\d+)s/
		if (ttl.find()) n.ttlSeconds = Integer.valueOf(ttl.group(1))
		for (int i = 0; i < body.size(); i++) {
			String l = body[i].trim()
			String next = i + 1 < body.size() ? body[i + 1].trim() : ''
			if (l.startsWith('Device-ID')) n.systemName = quoted(l)
			else if (l.startsWith('Port-ID')) n.portId = quoted(l)
			else if (l.startsWith('Platform')) n.systemDescription = n.systemDescription ?: quoted(l)
			else if (l.startsWith('Version String')) n.systemDescription = next ?: n.systemDescription
			else if (l.startsWith('Address')) { def m = l =~ /IPv[46] \(\d+\) (\S+)/; if (m.find()) n.mgmtAddresses << m.group(1) }
			else if (l.startsWith('Capability')) { int c = l.lastIndexOf(':'); if (c > 0) n.capabilities = l.substring(c + 1).split(/,\s*/).collect { String x -> x.trim() }.findAll { String x -> x } }
		}
	}

	static String afterColon(String l) {
		int c = l.lastIndexOf(': ')
		String v = c >= 0 ? l.substring(c + 2).trim() : null
		return v ?: null
	}

	static String quoted(String l) {
		def m = l =~ /'([^']*)'/
		return m.find() ? m.group(1) : afterColon(l)
	}
}
