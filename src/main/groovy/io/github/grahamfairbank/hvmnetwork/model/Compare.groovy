package io.github.grahamfairbank.hvmnetwork.model

/**
 * Compare hosts (mockup v0.6): what a Host Profile cannot see, side by side for two or more hosts, with a result per
 * row and the consequences (a bond on one port, VMs that cannot move to a host). Switch port numbers are expected to
 * differ, so upstream is compared by switch name, and cabling as a pattern. Pure.
 */
class Compare {

	/**
	 * @param topo Topology.build output
	 * @param portsByHost host id to its Ports.rows
	 * @param hostIds the hosts to compare, in order (2 or more)
	 */
	static Map build(Map topo, Map<Long, List<Map>> portsByHost, List<Long> hostIds) {
		List<Map> hosts = hostIds.collect { Long id -> (topo.hosts as List<Map>).find { it.id == id } }.findAll()
		List<Map> rows = []

		// Physical ports by name, labeled with their uplink.
		Set<String> portNames = new TreeSet<String>({ String a, String b -> Ports.naturalCompare(a, b) } as Comparator)
		hosts.each { Map h -> portsByHost[h.id as Long]?.each { portNames << (it.name as String) } }
		portNames.each { String p ->
			List<Map> cells = hosts.collect { Map h -> portsByHost[h.id as Long]?.find { it.name == p } }
			String sw = cells.findResult { it?.uplink?.switchName } as String
			List<String> values = cells.collect { Map c -> portText(c) }
			// Hearing only a server counts as hearing no switch.
			List keys = cells.collect { Map c -> c == null ? null : [c.link, c.speedMbps, c.upstream?.heard && !c.upstream.stale && !c.upstream.peerHost ? c.upstream.switch : null] }
			rows << row("${p}${sw ? " (${sw})" : ''}".toString(), values, keys.unique(false).size() == 1, 'port')
		}

		// Uplinks: mode and active member, then members up and LACP.
		Set<String> uplinkNames = new TreeSet<String>()
		hosts.each { Map h -> (h.uplinks as List<Map>).each { uplinkNames << (it.name as String) } }
		uplinkNames.each { String name ->
			List<Map> us = hosts.collect { Map h -> (h.uplinks as List<Map>).find { it.name == name } }
			List<Map> active = hosts.collect { Map h -> portsByHost[h.id as Long]?.find { it.uplink?.switchName == name && it.uplink?.role == 'active' } }
			List<String> modeVals = us.withIndex().collect { Map u, int i -> u == null ? 'Not on this host' : [u.mode ?: 'Single port', active[i] ? "${active[i].name} active" : null].findAll().join(', ') }
			if (us.any { it?.total > 1 }) {
				rows << row("${name} mode".toString(), modeVals, us.collect { it?.mode }.unique().size() == 1, 'uplink')
				List<String> members = us.collect { Map u ->
					if (u == null) return 'Not on this host'
					if (u.state == 'unknown') return 'Not read yet'
					String s = "${u.up} of ${u.total}".toString()
					if (u.lacp == Boolean.TRUE) s += ', LACP negotiated'
					if (u.lacp == Boolean.FALSE) s += ', LACP not negotiated'
					return s
				}
				rows << row("${name} active members".toString(), members, us.collect { it == null ? null : [it.up, it.total, it.lacp] }.unique().size() == 1, 'uplink')
			}
		}

		// Cabling pattern: which switches each uplink reaches.
		List<Map> patterns = hosts.collect { Map h -> (h.uplinks as List<Map>).findAll { it.total > 1 }.collectEntries { [(it.name): (it.upstreamSwitches as List).sort()] } }
		List<String> patternText = hosts.withIndex().collect { Map h, int i -> patternSentence(h.uplinks as List<Map>) }
		if (patterns.any { !it.isEmpty() }) rows << row('Cabling pattern', patternText, patterns.collect { it.collectEntries { k, v -> [(k): (v as List).size()] } }.unique().size() == 1, 'pattern')

		// Cable and optics, driver and firmware: the distinct values per host.
		List<String> cables = hosts.collect { Map h -> (portsByHost[h.id as Long] ?: []).collect { it.cable?.label }.findAll().unique().sort().join(', ') ?: 'Not read yet' }
		rows << row('Cable and optics', cables, cables.unique(false).size() == 1, 'cable')
		List<String> drivers = hosts.collect { Map h -> (portsByHost[h.id as Long] ?: []).collect { Map p -> p.driver ? [p.driver.driver, p.driver.version, p.driver.firmware ? "firmware ${p.driver.firmware}" : null].findAll().join(' ') : null }.findAll().unique().sort().join('; ') ?: 'Not read yet' }
		rows << row('Adapter driver and firmware', drivers, drivers.unique(false).size() == 1, 'driver')

		// VLANs carried.
		List<Set> carried = hosts.collect { Map h -> (h.rows as List<Map>).collect { it.laneId } as Set }
		List<String> laneText = hosts.withIndex().collect { Map h, int i ->
			Set others = carried.findAll { !it.is(carried[i]) }.inject([] as Set) { Set a, Set b -> a + b }
			List<Map> missing = (topo.lanes as List<Map>).findAll { others.contains(it.id) && !carried[i].contains(it.id) }
			List<Map> dead = (h.rows as List<Map>).findAll { it.state == 'none' }
			"${carried[i].size()} carried".toString() + (missing ? ", missing ${missing.collect { Topology.laneName(it) }.join(', ')}" : '') +
				(dead ? ", no link on ${dead.collect { Topology.laneName((topo.lanes as List<Map>).find { l -> l.id == it.laneId }) }.join(', ')}" : '')
		}
		rows << row('VLANs carried', laneText, laneText.collect { it.replaceFirst(/^\d+ carried/, '') }.unique().size() == 1 && carried.unique(false).size() == 1, 'vlans')

		List<Map> findings = []
		hosts.each { Map h ->
			(h.uplinks as List<Map>).findAll { it.total > 1 && it.state == 'some' }.each { Map u ->
				findings << [kind: 'Redundancy', title: "${u.name} on ${h.name} is on one port".toString(),
				             text: "${(portsByHost[h.id as Long] ?: []).findAll { it.uplink?.switchName == u.name && it.link == 'down' }.collect { it.name }.join(', ')} has no link. Traffic on ${u.name} on this host has no failover.".toString()]
			}
		}
		hosts.each { Map h ->
			List<Map> cant = []
			hosts.each { Map o ->
				if (o.is(h)) return
				(o.vms as List<Map>).each { Map v ->
					List<String> need = (v.nics as List<Map>).collect { it.laneId }.findAll().unique() as List<String>
					List<String> why = Topology.cannotCarry(h, need, topo.lanes as List<Map>)
					if (why) cant << [vm: v.name, why: why]
				}
			}
			if (cant) {
				List<String> reasons = cant.collect { it.why }.flatten().unique() as List<String>
				findings << [kind: 'Migration impact', title: "${cant.size()} VM${cant.size() == 1 ? '' : 's'} cannot move to ${h.name}".toString(),
				             text: "${Topology.joinAnd(cant.collect { it.vm as String }.take(5))}${cant.size() > 5 ? ' and others' : ''}: on ${h.name}, ${Topology.joinAnd(reasons)}.".toString()]
			}
		}
		return [hosts: hosts.collect { [id: it.id, name: it.name, reading: it.reading] }, rows: rows,
		        differences: rows.count { !it.match }, findings: findings]
	}

	static Map row(String item, List<String> values, boolean match, String kind) {
		return [item: item, values: values, match: match, kind: kind]
	}

	static String portText(Map c) {
		if (c == null) return 'Not on this host'
		if (c.link == 'unknown') return 'Not read yet'
		List<String> parts = [c.link == 'up' ? 'Up' : 'Down']
		if (c.speedMbps) parts << speed(c.speedMbps as Integer)
		if (c.upstream?.heard && c.upstream.peerHost) parts << "no switch heard (hears server ${c.upstream.switch})".toString()
		else if (c.upstream?.heard) parts << "${c.upstream.stale ? 'last heard ' : ''}${c.upstream.switch}${c.upstream.port ? ' ' + c.upstream.port : ''}".toString()
		else if (c.link == 'down') parts << 'nothing heard (no link)'
		else parts << 'nothing heard'
		return parts.join(', ')
	}

	static String speed(Integer mbps) {
		if (mbps == null) return null
		return mbps >= 1000 && mbps % 1000 == 0 ? "${mbps.intdiv(1000)} Gb".toString() : (mbps >= 1000 ? "${mbps / 1000} Gb".toString() : "${mbps} Mb".toString())
	}

	static String patternSentence(List<Map> uplinks) {
		List<Map> bonds = uplinks.findAll { it.total > 1 }
		if (!bonds) return 'No bonded uplinks'
		if (bonds.every { (it.upstreamSwitches as List).isEmpty() }) return 'No switch heard'
		List<String> parts = bonds.collect { Map u ->
			List s = u.upstreamSwitches as List
			if (s.isEmpty()) return "${u.name}: no switch heard".toString()
			return s.size() == 1 ? "${u.name} on ${s[0]} only".toString() : "${u.name} split across ${Topology.joinAnd(s.collect { it as String })}".toString()
		}
		return parts.join('; ')
	}
}
