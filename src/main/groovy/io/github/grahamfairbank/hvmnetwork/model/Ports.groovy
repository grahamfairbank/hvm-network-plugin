package io.github.grahamfairbank.hvmnetwork.model

import io.github.grahamfairbank.hvmnetwork.parse.BondStatus
import io.github.grahamfairbank.hvmnetwork.parse.DriverInfo
import io.github.grahamfairbank.hvmnetwork.parse.HostSnapshot
import io.github.grahamfairbank.hvmnetwork.parse.LinkState
import io.github.grahamfairbank.hvmnetwork.parse.ModuleInfo
import io.github.grahamfairbank.hvmnetwork.parse.Neighbor

/**
 * One row per physical port of a host, as the Host ports screen shows it (mockup v0.6): uplink (virtual switch, bond
 * mode and this port's role), link, speed, cable, upstream (switch and port, how it was heard) or why nothing was
 * heard. Pure: built from the inventory's virtual switches and the host's last snapshot, so tests need no Morpheus.
 *
 * Upstream method order (brief v0.6): the LLDP daemon, then the network listener, then a capture the user started;
 * when nothing is heard the row says why.
 */
class Ports {

	static final Set<String> VIRTUAL_DRIVERS = ['vmxnet3', 'virtio_net', 'e1000', 'e1000e', 'vmxnet', 'hv_netvsc', 'xen_netfront'] as Set
	static final Map<String, String> SOURCE_LABEL = ['lldp-daemon': 'LLDP daemon', listener: 'Network listener']

	/**
	 * @param hostId the host
	 * @param inventoryHost the host as Inventory.host() maps it (used when there is no reading yet)
	 * @param switches the inventory's virtual switches (all hosts)
	 * @param snapshot the host's last snapshot, or null
	 * @param captures port to capture state (HostReader.capturesFor)
	 * @param blinks port to blink state (HostReader.blinksFor)
	 */
	static List<Map> rows(Long hostId, Map inventoryHost, List<Map> switches, HostSnapshot snapshot, Map<String, Map> captures, Map<String, Map> blinks, long now) {
		Map<String, Map> uplinkOf = uplinksByPort(hostId, switches)
		List<String> names
		Map<String, LinkState.Port> link = [:]
		if (snapshot?.ports) {
			snapshot.ports.each { link[it.name] = it }
			names = snapshot.ports.collect { it.name }
		} else {
			names = ((inventoryHost?.interfaces ?: []) as List<Map>).findAll { it.type == 'physical' }.collect { it.name as String }
		}
		return names.sort { a, b -> naturalCompare(a, b) }.collect { String p ->
			LinkState.Port lp = link[p]
			String state = linkState(lp?.state)
			Map sw = uplinkOf[p]
			Map row = [
				name     : p,
				link     : state,
				speedMbps: state == 'up' ? lp?.speedMbps : null,
				uplink   : uplink(p, sw, snapshot, state),
				cable    : cable(p, snapshot, state),
				upstream : upstream(p, snapshot, state, captures?.get(p), now),
				driver   : driver(snapshot?.drivers?.get(p)),
			]
			Map b = blinks?.get(p)
			if (b) row.blink = [untilMs: Math.max(0L, (b.until as Long) - now), error: b.error]
			return row
		}
	}

	/**
	 * Marks upstream neighbors that are other HVM hosts of the cluster (heard through a switch that doesn't take part
	 * in LLDP, or a host-to-host link): they are not the upstream switch, so the screens don't compare or list them
	 * as one. Returns the same rows.
	 */
	static List<Map> markPeers(List<Map> rows, Collection<String> hostNames) {
		Set<String> names = (hostNames ?: []).findAll().collect { (it as String).toLowerCase() } as Set<String>
		rows?.each { Map r ->
			Map u = r.upstream as Map
			if (u?.heard && names.contains(((u.switch ?: '') as String).toLowerCase())) u.peerHost = true
		}
		return rows
	}

	/** Kernel operstate to up, down or unknown. */
	static String linkState(String operstate) {
		if (operstate == 'up') return 'up'
		if (operstate in ['down', 'lowerlayerdown', 'notpresent', 'dormant']) return 'down'
		return 'unknown'
	}

	/** Port name to [switchId, switchName, bondMode, syncStatus] for this host, from the virtual switch uplinks. */
	static Map<String, Map> uplinksByPort(Long hostId, List<Map> switches) {
		Map<String, Map> out = [:]
		(switches ?: []).each { Map sw ->
			(sw.uplinks ?: []).findAll { it.serverId == hostId }.each { Map u ->
				[u.nic1, u.nic2].findAll().each { String nic ->
					out[nic] = [switchId: sw.id, switchName: sw.name, bondMode: sw.bondMode, syncStatus: u.syncStatus, uplinkName: sw.uplinkName]
				}
			}
		}
		return out
	}

	static String modeLabel(String code) {
		switch (code) {
			case 'active-backup': return 'Active-backup'
			case '802.3ad': return 'LACP'
			case 'balance-rr': return 'Round-robin'
			case 'balance-xor': return 'XOR'
			case 'balance-tlb': return 'Transmit load balancing'
			case 'balance-alb': return 'Adaptive load balancing'
			case 'broadcast': return 'Broadcast'
			case null: return null
			default: return code
		}
	}

	static Map uplink(String port, Map sw, HostSnapshot snap, String link) {
		String bondName = snap?.bondOf(port)
		BondStatus bond = bondName ? snap.bonds[bondName] : null
		String mode = bond?.modeCode ?: sw?.bondMode
		Map u = [switchId: sw?.switchId, switchName: sw?.switchName, bond: bondName, mode: modeLabel(mode)]
		if (!sw && !bond) return u + [role: null]
		if (!bond) {
			u.role = mode ? null : 'single port'
			return u
		}
		BondStatus.Member m = bond.members.find { it.name == port }
		boolean memberUp = (m?.miiStatus ?: '').equalsIgnoreCase('up') && link != 'down'
		if (bond.modeCode == 'active-backup') {
			if (!memberUp) { u.role = 'down'; u.warn = true }
			else u.role = bond.activeMember == port ? 'active' : 'standby'
		} else if (bond.modeCode == '802.3ad') {
			Boolean lacp = bond.lacpNegotiated()
			if (!memberUp) { u.role = 'out of bond'; u.warn = true }
			else if (lacp == Boolean.FALSE) { u.role = 'LACP not negotiated'; u.warn = true }
			else u.role = 'in bond, switch answering'
		} else {
			u.role = memberUp ? 'in bond' : 'down'
			if (!memberUp) u.warn = true
		}
		if (m?.failureCount) u.failures = m.failureCount
		return u
	}

	static Map cable(String port, HostSnapshot snap, String link) {
		if (snap == null) return [label: null]
		ModuleInfo m = snap.modules[port]
		if (m) {
			String label = m.cableType ?: m.connector ?: m.identifier ?: 'Module'
			List<String> detail = []
			if (m.lengthCopperM) detail << "${m.lengthCopperM} m".toString()
			if (m.vendor) detail << ([m.vendor, m.partNumber].findAll().join(' '))
			Map c = [label: label, detail: detail.join(', ') ?: null]
			if (link == 'down' && !(label.toLowerCase().contains('copper'))) { c.detail = 'module present, no light'; c.warn = true }
			return c
		}
		DriverInfo d = snap.drivers[port]
		if (d?.driver && VIRTUAL_DRIVERS.contains(d.driver)) return [label: 'Virtual adapter', detail: d.driver]
		if (snap.moduleUnsupported.contains(port)) return [label: 'Not reported', detail: 'built-in port or no module readout']
		return [label: 'Not reported']
	}

	static Map driver(DriverInfo d) {
		if (d == null) return null
		return [driver: d.driver, version: d.version, firmware: d.firmware ?: null]
	}

	/** The upstream switch and port by the method order, or why nothing was heard. */
	static Map upstream(String port, HostSnapshot snap, String link, Map capture, long now) {
		Map cap = capture ? captureView(capture, now) : null
		if (snap == null) return [heard: false, reason: 'Not read yet.', capture: cap]
		List<Neighbor> found = []
		if (snap.lldpdState == 'active') found = snap.daemonNeighbors.findAll { it.port == port }
		if (!found) found = snap.listenerNeighbors.findAll { it.port == port }
		Neighbor capN = (capture?.state == 'done' && capture?.heard) ? capture.neighbor as Neighbor : null
		if (!found && capN) found = [capN]
		if (found) {
			// Prefer a switch: not a server, then a neighbor that says it is a bridge only. A host behind a switch that
			// takes no part in LLDP hears the other hosts' lldpd instead.
			List<Neighbor> switches = found.findAll { !looksLikeServer(it) }
			List<Neighbor> pool = switches ?: found
			Neighbor n = pool.find { it.capabilities?.any { c -> c.toLowerCase().contains('bridge') } && !it.capabilities?.any { c -> c.toLowerCase().contains('router') } } ?: pool[0]
			Map u = [heard: true, switch: n.systemName ?: n.chassisId, port: portLabel(n), portDescription: n.portDescription,
			         source: n.source == 'capture' ? "${n.protocol ?: 'LLDP'} capture".toString() : SOURCE_LABEL[n.source] ?: n.source,
			         protocol: n.protocol, more: found.size() - 1, capture: cap]
			// The daemon keeps a neighbor until its TTL ends, so a port that just lost link still lists it.
			if (link == 'down') u.stale = true
			if (!switches) u.peerHost = true
			if (n.mgmtAddresses) u.mgmtAddress = n.mgmtAddresses[0]
			if (n.vlans) u.vlans = n.vlans
			return u
		}
		Map u = [heard: false, capture: cap, canCapture: link == 'up']
		if (link == 'down') u.reason = 'No link on this port, so nothing can be heard.'
		else if (snap.firmwareLldpAgentOn(port)) u.reason = "The adapter's own LLDP agent is on. It can take the switch's LLDP before the host sees it."
		else if (capture?.state == 'running') u.reason = "Listening for ${(capture.protocol as String).toUpperCase()}…".toString()
		else if (capture?.state == 'done' && capture.error) u.reason = "The capture failed: ${capture.error}".toString()
		else if (capture?.state == 'done') u.reason = "Nothing heard in a ${capture.protocol == 'cdp' ? 65 : 35} s ${(capture.protocol as String).toUpperCase()} capture.".toString()
		else if (snap.lldpdState == 'active') u.reason = 'No LLDP heard by the LLDP daemon or the network listener. The switch may not send LLDP, or may send only CDP.'
		else u.reason = 'No LLDP heard by the network listener, and the LLDP daemon is not running on this host.'
		return u
	}

	static Map captureView(Map c, long now) {
		Map v = [state: c.state, protocol: c.protocol]
		if (c.state == 'done') { v.heard = c.heard == true; if (c.readAt) v.ageMs = Math.max(0L, now - (c.readAt as Long)) }
		if (c.error) v.error = c.error
		return v
	}

	static final java.util.regex.Pattern MAC = ~/^(?i)[0-9a-f]{2}([:-][0-9a-f]{2}){5}$/
	static final java.util.regex.Pattern SERVER_OS = ~/^(?i)(ubuntu|debian|red hat|rhel|rocky|almalinux|centos|suse|sles|opensuse|fedora|oracle linux|linux \S+ \d)\b.*/

	/**
	 * A neighbor that is a server running lldpd, not a switch: its port ID is a MAC address (lldpd's default on a
	 * server; switches send a port name such as swp1 or Gi1/0/1) and its description starts with a server OS name.
	 * Switch OSes built on Linux (Cumulus, SONiC, EOS) describe themselves by product name, so they don't match.
	 */
	static boolean looksLikeServer(Neighbor n) {
		boolean macPort = (n.portIdType ?: '').toLowerCase() == 'mac' || (n.portId && MAC.matcher(n.portId).matches())
		return macPort && n.systemDescription && SERVER_OS.matcher(n.systemDescription.trim()).matches()
	}

	/** The neighbor's port as a person reads it: its port ID unless that is a MAC address, then its description. */
	static String portLabel(Neighbor n) {
		String id = n.portId
		if (id && !MAC.matcher(id).matches()) return id
		return n.portDescription ?: id
	}

	static int naturalCompare(String a, String b) {
		def ma = a =~ /^(\D*)(\d+)(.*)$/
		def mb = b =~ /^(\D*)(\d+)(.*)$/
		if (ma.matches() && mb.matches() && ma.group(1) == mb.group(1)) {
			int c = Long.compare(Long.parseLong(ma.group(2)), Long.parseLong(mb.group(2)))
			return c != 0 ? c : ma.group(3) <=> mb.group(3)
		}
		return a <=> b
	}
}
