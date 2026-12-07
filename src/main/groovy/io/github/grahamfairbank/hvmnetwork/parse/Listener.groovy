package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** networkctl lldp: neighbors heard by the built-in network listener (systemd-networkd). */
@CompileStatic
class Listener {
	static final Map<String, String> CAPS = [b: 'Bridge', r: 'Router', w: 'WLAN AP', s: 'Station', o: 'Other',
		p: 'Repeater', t: 'Telephone', d: 'DOCSIS', c: 'Customer VLAN', S: 'Service VLAN', m: 'TPMR']

	static List<Neighbor> parse(String text) {
		return Table.parse(text, 'LINK').findAll { it['LINK'] }.collect { Map<String, String> r ->
			Neighbor n = new Neighbor(port: r['LINK'], source: 'listener', protocol: 'LLDP')
			n.systemName = r['SYSTEM-NAME'] ?: null
			n.systemDescription = r['SYSTEM-DESCRIPTION'] ?: null
			n.chassisId = r['CHASSIS-ID'] ?: null
			n.portId = r['PORT-ID'] ?: null
			n.portDescription = r['PORT-DESCRIPTION'] ?: null
			String caps = r['CAPS'] ?: ''
			n.capabilities = caps.toList().findAll { it != '.' && CAPS.containsKey(it) }.collect { CAPS[it] }
			return n
		}
	}

	/** The "N neighbor(s) listed." count, or null when absent. */
	static Integer listedCount(String text) {
		def m = (text ?: '') =~ /(\d+) neighbors? listed|(\d+) neighbor\(s\) listed/
		if (!m.find()) return null
		return Integer.valueOf(m.group(1) ?: m.group(2))
	}
}
