package io.github.grahamfairbank.hvmnetwork.parse

import groovy.json.JsonSlurper

/**
 * lldpcli show neighbors, in either JSON shape:
 * <ul>
 * <li>{@code -f json0} (what the plugin runs): every value is a list of objects, names are fields
 *     ({@code "name": [{"value": "peer-2"}]}), so one and many neighbors have the same shape;</li>
 * <li>{@code -f json} (the first handoff sample): objects keyed by name ({@code "chassis": {"peer-2": {...}}}), and a
 *     single item collapses from a list to an object.</li>
 * </ul>
 * Anything not understood is skipped, never fatal.
 */
class LldpDaemon {

	/** The output was not the daemon's JSON (a warning, "command not found"...): not the same as "no neighbors". */
	static class UnreadableOutput extends RuntimeException {
		UnreadableOutput(String m) { super(m) }
	}

	static List<Neighbor> parse(String text) {
		if (!text?.trim()) return []
		Object root
		try {
			// The daemon can print a warning line before the JSON; start at the first brace.
			int brace = text.indexOf('{')
			if (brace < 0) throw new IllegalArgumentException('no JSON in the output')
			root = new JsonSlurper().parseText(text.substring(brace))
		} catch (Exception e) {
			throw new UnreadableOutput('The LLDP daemon output could not be read.')
		}
		List<Neighbor> out = []
		Object lldp = (root instanceof Map) ? root.lldp : null
		// json0: "lldp": [ { "interface": [ {...}, ... ] } ];  json: "lldp": { "interface": [ { "ens34": {...} } ] } or one object
		list(lldp).each { Object l ->
			if (!(l instanceof Map)) return
			list(l.interface).each { Object item ->
				if (!(item instanceof Map)) return
				if (item.containsKey('name') && !(item.name instanceof Map)) {
					Neighbor n = fromJson0(item as Map)
					if (n) out << n
				} else {
					(item as Map).each { k, v -> if (v instanceof Map) { Neighbor n = fromJson(k as String, v as Map); if (n) out << n } }
				}
			}
		}
		return out
	}

	// ---- json0 --------------------------------------------------------------------------------------

	static Neighbor fromJson0(Map i) {
		Neighbor n = new Neighbor(port: v0(i.name), source: 'lldp-daemon', protocol: i.via as String, age: i.age as String)
		Map ch = first(i.chassis)
		if (ch) {
			Map id = first(ch.id)
			n.chassisId = id?.value as String
			n.chassisIdType = id?.type as String
			n.systemName = v0(ch.name)
			n.systemDescription = v0(ch.descr)
			n.mgmtAddresses = list(ch.'mgmt-ip').collect { (it instanceof Map ? it.value : it) as String }.findAll()
			n.capabilities = list(ch.capability).findAll { it instanceof Map && it.enabled == true }.collect { it.type as String }
		}
		Map p = first(i.port)
		if (p) {
			Map id = first(p.id)
			n.portId = id?.value as String
			n.portIdType = id?.type as String
			n.portDescription = v0(p.descr)
			String ttl = v0(p.ttl) ?: (first(i.ttl)?.ttl as String)
			n.ttlSeconds = ttl ==~ /\d+/ ? Integer.valueOf(ttl) : null
		}
		vlans(n, list(i.vlan))
		return n.port ? n : null
	}

	// ---- json ---------------------------------------------------------------------------------------

	static Neighbor fromJson(String port, Map i) {
		Neighbor n = new Neighbor(port: port, source: 'lldp-daemon', protocol: i.via as String, age: i.age as String)
		Object chassis = i.chassis
		if (chassis instanceof Map) {
			Map cm = chassis as Map
			// Keyed by system name, unless the neighbor sent none: then the fields sit directly in chassis.
			Map.Entry e = cm.find { k, v -> v instanceof Map && (v as Map).containsKey('id') } as Map.Entry
			Map ch = e ? e.value as Map : cm
			if (e) n.systemName = e.key as String
			Object id = ch.id
			if (id instanceof Map) { n.chassisId = id.value as String; n.chassisIdType = id.type as String }
			n.systemDescription = ch.descr as String
			n.mgmtAddresses = list(ch.'mgmt-ip').collect { it as String }
			n.capabilities = list(ch.capability).findAll { it instanceof Map && it.enabled == true }.collect { it.type as String }
		}
		Object p = i.port
		if (p instanceof Map) {
			Object id = p.id
			if (id instanceof Map) { n.portId = id.value as String; n.portIdType = id.type as String }
			n.portDescription = p.descr as String
			String ttl = p.ttl as String
			n.ttlSeconds = ttl ==~ /\d+/ ? Integer.valueOf(ttl) : null
		}
		vlans(n, list(i.vlan))
		return n
	}

	static void vlans(Neighbor n, List vl) {
		vl.each { Object v ->
			if (!(v instanceof Map)) return
			String id = (v['vlan-id'] ?: v.id) as String
			if (id ==~ /\d{1,4}/) {
				n.vlans << Integer.valueOf(id)
				if (v.pvid == true || v.pvid == 'yes') n.pvid = Integer.valueOf(id)
			}
		}
	}

	static List list(Object o) {
		if (o == null) return []
		return o instanceof List ? (List) o : [o]
	}

	static Map first(Object o) {
		Object f = list(o) ? list(o)[0] : null
		return f instanceof Map ? (Map) f : null
	}

	/** The first "value" of a json0 field: [{"value": "x"}] -> "x". */
	static String v0(Object o) {
		Object f = list(o) ? list(o)[0] : null
		if (f instanceof Map) return (f.value ?: f.name) as String
		return f as String
	}
}
