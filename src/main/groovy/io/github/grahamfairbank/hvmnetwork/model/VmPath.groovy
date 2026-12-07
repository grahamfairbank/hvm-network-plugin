package io.github.grahamfairbank.hvmnetwork.model

/**
 * VM path (mockup v0.6): the VM's virtual NICs, their VLANs, the host uplink (virtual switch) that carries each, and
 * that uplink's physical ports with link and upstream; then which hosts carry all of the VM's VLANs. Pure.
 */
class VmPath {

	/**
	 * @param topo Topology.build output
	 * @param vm the VM as Inventory.vm maps it
	 * @param hostPorts Ports.rows of the VM's host, or null when unknown
	 */
	static Map build(Map topo, Map vm, List<Map> hostPorts) {
		List<Map> lanes = topo.lanes as List<Map>
		List<Map> hosts = topo.hosts as List<Map>
		Map host = hosts.find { it.id == vm.hostId }
		List<Map> nics = ((vm.nics ?: []) as List<Map>).collect { Map n ->
			String laneId = n.networkId != null ? "net-${n.networkId}".toString() : null
			Map lane = lanes.find { it.id == laneId }
			Map row = host ? (host.rows as List<Map>).find { it.laneId == laneId } : null
			Map uplink = row ? (host.uplinks as List<Map>).find { it.name == row.uplink } : null
			List<Map> ports = uplink ? (uplink.ports as List<String>).collect { String p ->
				Map pr = hostPorts?.find { it.name == p }
				[name: p, link: pr?.link ?: 'unknown', speed: Compare.speed(pr?.speedMbps as Integer),
				 upstream: pr?.upstream?.heard && !pr.upstream.peerHost ? "${pr.upstream.stale ? 'last heard ' : ''}${pr.upstream.switch}${pr.upstream.port ? ' ' + pr.upstream.port : ''}".toString() : null,
				 role: pr?.uplink?.role]
			} : []
			[name: n.name, ip: n.ip, laneId: laneId, vlanId: lane?.vlanId ?: n.vlanId, networkName: lane?.label ?: n.networkName,
			 uplink: uplink ? [name: uplink.name, mode: uplink.mode, up: uplink.up, total: uplink.total, state: uplink.state, lacp: uplink.lacp] : null,
			 notOnHost: lane != null && row == null && host != null,
			 ports: ports]
		}
		List<String> need = nics.collect { it.laneId }.findAll().unique() as List<String>
		List<Map> can = []
		List<Map> cannot = []
		hosts.each { Map h ->
			List<String> why = Topology.cannotCarry(h, need, lanes)
			if (why) cannot << [id: h.id, name: h.name, missing: why]
			else can << [id: h.id, name: h.name]
		}
		List<Map> redundancy = nics.collect { it.uplink }.findAll().unique { it.name }.collect { Map u ->
			Map full = (host?.uplinks as List<Map>)?.find { it.name == u.name }
			[name: u.name, up: u.up, total: u.total, state: u.state, switches: full?.upstreamSwitches ?: []]
		}
		return [vm: [id: vm.id, name: vm.name, powerState: vm.powerState], host: host ? [id: host.id, name: host.name, reading: host.reading] : null,
		        nics: nics, canRunOn: can, cannotRunOn: cannot, redundancy: redundancy, needsLanes: need.size()]
	}
}
