package io.github.grahamfairbank.hvmnetwork.model

import io.github.grahamfairbank.hvmnetwork.parse.HostSnapshot

/**
 * The Network topology screen's model (mockup v0.6), from the inventory (Inventory.read) and the hosts' last
 * readings. Pure, so tests need no Morpheus.
 *
 * <ul>
 * <li><b>Lanes</b>: one per Morpheus network (its VLAN) and one per host segment of a virtual switch that no network
 *     already covers (live migration, NFS, iSCSI, management). A network belongs to the virtual switch whose bridge
 *     name it shares (Morpheus 9.1).</li>
 * <li><b>Hosts</b>: each host's uplinks (virtual switches it has an uplink on, their ports, link n of m, LACP state),
 *     one row per lane it carries with the host IP on it, the lanes it does not carry, and its VMs.</li>
 * <li><b>Warnings</b>: ports down in an uplink, LACP not negotiated, an uplink Morpheus reports out of sync, and
 *     lanes other hosts carry but this one doesn't.</li>
 * </ul>
 */
class Topology {

	static final Map<String, String> TRAFFIC = [
		'management': 'Management', 'live-migration': 'Live migration', 'data-nfs': 'NFS storage',
		'data-iscsi': 'iSCSI storage', 'vm': 'VM traffic', 'storage': 'Storage', 'backup': 'Backup',
	]

	static String trafficLabel(String t) {
		return TRAFFIC[t] ?: (t ? t.replace('-', ' ').capitalize() : 'Other')
	}

	/**
	 * @param inv Inventory.read output
	 * @param readings host id to its last reading ([snapshot: HostSnapshot, readAt, ok, error]); may be empty
	 */
	static Map build(Map inv, Map<Long, Map> readings, long now) {
		List<Map> switches = (inv.virtualSwitches ?: []) as List<Map>
		List<Map> lanes = lanes(inv)
		List<Map> hosts = ((inv.hosts ?: []) as List<Map>).collect { Map h -> host(h, inv, lanes, switches, readings?.get(h.id as Long), now) }
		// Lanes other hosts carry but this one doesn't (only where its switch is known).
		lanes.each { Map l -> l.hosts = hosts.count { Map h -> (h.rows as List<Map>).any { it.laneId == l.id } } }
		List<Map> warnings = []
		hosts.each { Map h ->
			(h.missing as List<Map>).each { Map m ->
				Map lane = lanes.find { it.id == m.laneId }
				if (lane && (lane.hosts as int) > 0) {
					String text = "${laneName(lane)} is not on ${h.name}.".toString()
					(h.notes as List) << [text: text, warn: true]
					warnings << [hostId: h.id, text: text]
				}
			}
			(h.uplinks as List<Map>).each { Map u -> (u.issues as List<String>).each { String i -> warnings << [hostId: h.id, text: "${h.name}: ${i}".toString()] } }
		}
		List<Map> vms = (inv.vms ?: []) as List<Map>
		return [
			cluster        : inv.cluster,
			lanes          : lanes,
			hosts          : hosts,
			warnings       : warnings,
			vmsTotal       : vms.size(),
			truncated      : inv.truncated == true,
			someVmsHidden  : inv.someVmsHidden == true,
			virtualSwitchesAvailable: inv.virtualSwitchesAvailable != false,
		]
	}

	/**
	 * Why a host can't carry these lanes, one phrase each, or an empty list: the lane is not on the host, or its
	 * uplink there has no working port (configured, but a VM moved there would have no network).
	 */
	static List<String> cannotCarry(Map host, Collection<String> laneIds, List<Map> lanes) {
		List<String> out = []
		laneIds.each { String id ->
			Map lane = lanes.find { it.id == id }
			Map row = (host.rows as List<Map>).find { it.laneId == id }
			if (row == null) out << "${laneName(lane)} not present".toString()
			else if (row.state == 'none') out << "${laneName(lane)} has no link (${row.uplink} down)".toString()
		}
		return out
	}

	static String laneName(Map lane) {
		if (!lane.vlanId) return "${lane.label} (untagged)".toString()
		// Network names often carry the VLAN already ("App (VLAN 101)"): don't say it twice.
		String label = lane.label as String
		return (label ==~ /(?i).*\bVLAN\s*${lane.vlanId}\b.*/) ? label : "VLAN ${lane.vlanId} ${label}".toString()
	}

	static List<Map> lanes(Map inv) {
		List<Map> switches = (inv.virtualSwitches ?: []) as List<Map>
		Map<String, Map> byBridge = switches.findAll { it.bridgeName }.collectEntries { [(it.bridgeName): it] }
		List<Map> out = []
		((inv.networks ?: []) as List<Map>).each { Map n ->
			Map sw = byBridge[n.bridgeName]
			Integer vlan = (n.vlanId as Integer) ?: null
			out << [id: "net-${n.id}".toString(), vlanId: vlan, label: n.name, kind: 'vm', networkId: n.id,
			        switchId: sw?.id, switchName: sw?.name, cidr: n.cidr]
		}
		switches.each { Map sw ->
			(sw.segments ?: []).each { Map seg ->
				String t = seg.trafficType as String
				if (t == 'vm') return
				Integer vlan = (seg.vlanId as Integer) ?: null
				// An untagged host segment on a switch that already has an untagged network shares its lane.
				Map same = out.find { it.switchId == sw.id && it.vlanId == vlan && (it.kind == 'vm' || it.trafficType == t) }
				if (same) {
					if (same.kind == 'vm' && !same.hostTraffic) same.hostTraffic = trafficLabel(t)
					return
				}
				out << [id: "seg-${sw.id}-${vlan ?: 'u'}-${t}".toString(), vlanId: vlan, label: trafficLabel(t), kind: 'host',
				        trafficType: t, switchId: sw.id, switchName: sw.name]
			}
		}
		return out.sort { a, b -> ((a.vlanId ?: 0) as Integer) <=> ((b.vlanId ?: 0) as Integer) ?: (a.label as String) <=> (b.label as String) }
	}

	static Map host(Map h, Map inv, List<Map> lanes, List<Map> switches, Map reading, long now) {
		Long hid = h.id as Long
		HostSnapshot snap = reading?.snapshot as HostSnapshot
		List<Map> ports = Ports.markPeers(Ports.rows(hid, h, switches, snap, null, null, now), ((inv.hosts ?: []) as List<Map>).collect { it.name as String })
		Map<String, Map> portByName = ports.collectEntries { [(it.name): it] }
		List<Map> ifaces = (h.interfaces ?: []) as List<Map>

		List<Map> uplinks = switches.findAll { Map sw -> (sw.uplinks ?: []).any { it.serverId == hid } }.collect { Map sw ->
			Map u = (sw.uplinks as List<Map>).find { it.serverId == hid }
			List<String> names = [u.nic1, u.nic2].findAll() as List<String>
			List<Map> pr = names.collect { portByName[it] }.findAll()
			int up = pr.count { it.link == 'up' } as int
			boolean known = snap != null && pr.size() == names.size() && pr.every { it.link != 'unknown' }
			String state = !known ? 'unknown' : (up == names.size() ? 'all' : (up == 0 ? 'none' : 'some'))
			String mode = Ports.modeLabel(sw.bondMode as String) ?: (names.size() > 1 ? 'Bond' : null)
			Boolean lacp = null
			if (snap && sw.bondMode == '802.3ad') {
				String b = names.collect { snap.bondOf(it) }.find()
				lacp = b ? snap.bonds[b].lacpNegotiated() : null
			}
			List<String> issues = []
			pr.findAll { it.link == 'down' }.each { issues << "${sw.name} port ${it.name} is down.".toString() }
			if (lacp == Boolean.FALSE) issues << "${sw.name}: LACP did not negotiate with the switch.".toString()
			if (u.syncStatus && u.syncStatus != 'in-sync') issues << "${sw.name}: Morpheus reports the uplink as ${u.syncStatus}.".toString()
			List<String> upstreamSwitches = pr.collect { it.upstream?.heard && !it.upstream.stale && !it.upstream.peerHost ? it.upstream.switch : null }.findAll().unique() as List<String>
			[switchId: sw.id, name: sw.name, mode: mode, ports: names, up: up, total: names.size(), state: state, lacp: lacp,
			 syncStatus: u.syncStatus, mtu: sw.mtu, issues: issues, upstreamSwitches: upstreamSwitches]
		}
		Map<Object, Map> uplinkBySwitch = uplinks.collectEntries { [(it.switchId): it] }

		List<Map> rows = []
		List<Map> missing = []
		lanes.each { Map l ->
			if (l.switchId == null) return
			Map u = uplinkBySwitch[l.switchId]
			if (u == null) { missing << [laneId: l.id]; return }
			rows << [laneId: l.id, vlanId: l.vlanId, label: l.label, kind: l.kind, hostIp: hostIp(l, switches.find { it.id == l.switchId }, ifaces),
			         uplink: u.name, ports: u.ports, up: u.up, total: u.total, state: u.state]
		}

		List<Map> notes = []
		uplinks.each { Map u ->
			List<Map> carried = rows.findAll { it.uplink == u.name }
			if (!carried) return
			List<Integer> tagged = carried.findAll { it.vlanId }.collect { it.vlanId as Integer }
			List<String> untagged = carried.findAll { !it.vlanId }.collect { it.label as String }
			List<String> parts = []
			if (tagged) parts << "VLAN ${joinAnd(tagged.collect { it.toString() })} tagged".toString()
			if (untagged) parts << "${joinAnd(untagged)} untagged".toString()
			String text = "${u.name}${u.mode ? " (${u.mode})" : ''} carries ${parts.join(' and ')}${u.total > 1 ? ' on one trunk' : ''}.".toString()
			if (u.issues) text += ' ' + (u.issues as List<String>).collect { (it as String).replaceFirst(/^${java.util.regex.Pattern.quote(u.name as String)}:? /, '').capitalize() }.join(' ')
			notes << [text: text, warn: !(u.issues as List).isEmpty()]
		}

		List<Map> vms = ((inv.vms ?: []) as List<Map>).findAll { it.hostId == hid }.collect { Map v -> vm(v) }
		Map out = [id: hid, name: h.name, status: h.status, uplinks: uplinks, rows: rows, missing: missing, notes: notes, vms: vms,
		           warnings: (uplinks.sum(0) { (it.issues as List).size() } as int)]
		out.reading = reading == null ? [state: 'none'] :
			(reading.ok ? [state: 'ok', ageMs: Math.max(0L, now - (reading.readAt as Long))] : [state: 'error', error: reading.error, ageMs: Math.max(0L, now - ((reading.readAt ?: now) as Long))])
		return out
	}

	static Map vm(Map v) {
		return [id: v.id, name: v.name, powerState: v.powerState,
		        nics: ((v.nics ?: []) as List<Map>).collect { Map n -> [name: n.name, ip: n.ip, vlanId: n.vlanId, networkName: n.networkName,
		                                                          laneId: n.networkId != null ? "net-${n.networkId}".toString() : null] }]
	}

	/** The host's IP on a lane: the bridge VLAN interface, the uplink VLAN interface, or the bridge itself (untagged). */
	static String hostIp(Map lane, Map sw, List<Map> ifaces) {
		if (sw == null) return null
		List<String> names = []
		if (lane.vlanId) {
			names += ["${sw.bridgeName}.${lane.vlanId}".toString(), "${sw.uplinkName}.${lane.vlanId}".toString()]
		} else {
			names << (sw.bridgeName as String)
			(sw.segments ?: []).findAll { !it.vlanId && it.interfaceName }.each { names << (it.interfaceName as String) }
		}
		for (String n : names) {
			Map i = ifaces.find { it.name == n && it.ip }
			if (i) return i.ip as String
		}
		return null
	}

	static String joinAnd(List<String> l) {
		if (l.size() <= 1) return l ? l[0] : ''
		return l.subList(0, l.size() - 1).join(', ') + ' and ' + l[-1]
	}
}
