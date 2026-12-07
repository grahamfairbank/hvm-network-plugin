package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.data.DataQuery
import com.morpheusdata.model.Account
import com.morpheusdata.model.ComputeServer
import com.morpheusdata.model.ComputeServerGroup
import com.morpheusdata.model.ComputeServerInterface
import com.morpheusdata.model.Network
import groovy.util.logging.Slf4j

/**
 * Reads one cluster's network inventory from Morpheus: hosts and their interfaces, the networks (VLAN IDs and the
 * bridge they map to), HVM virtual switches with segments and per-host uplinks (Morpheus 9.1), and the VMs on those
 * hosts with every virtual NIC. Read-only; plain maps out, so the route returns JSON and tests need no Morpheus.
 *
 * Tenant scoping, for users outside the master tenant: only hosts, VMs and networks their tenant owns. Anything whose
 * owner can't be read is left out (fail closed). A NIC on a hidden network keeps no network id, name or VLAN.
 *
 * Full server records are slow through the Plugin API (0.35 to 1.2 s each on the lab), so VMs are found as identity
 * projections (fast), capped, then loaded by id in batches.
 */
@Slf4j
class Inventory {

	static final int MAX_VMS = 2000
	static final int BATCH = 50

	final MorpheusContext morpheus

	Inventory(MorpheusContext morpheus) {
		this.morpheus = morpheus
	}

	/** The cluster, or null when it doesn't exist or the account may not see it. */
	ComputeServerGroup cluster(Long clusterId, Account account) {
		ComputeServerGroup g = Safe.get { morpheus.services.cluster.get(clusterId) } as ComputeServerGroup
		if (g == null) return null
		return Tenancy.mayView(account, Safe.id { g.owner?.id }) ? g : null
	}

	/** A server (host or VM), or null when it doesn't exist or the account may not see it. */
	ComputeServer server(Long serverId, Account account) {
		ComputeServer s = Safe.get { morpheus.services.computeServer.get(serverId) } as ComputeServer
		if (s == null) return null
		return Tenancy.mayView(account, Safe.id { s.account?.id }) ? s : null
	}

	/** The cluster an HVM host belongs to, if the account may see it. */
	ComputeServerGroup clusterOf(ComputeServer host, Account account) {
		Long gid = Safe.id { host.serverGroup?.id }
		return gid == null ? null : cluster(gid, account)
	}

	/** The cluster's HVM hosts the account may see, sorted by name. */
	List<ComputeServer> hosts(ComputeServerGroup cluster, Account account) {
		List<ComputeServer> members = morpheus.services.computeServer.list(new DataQuery().withFilter('serverGroup.id', cluster.id)) ?: []
		boolean master = Tenancy.isMaster(account)
		return members.findAll { ComputeServer h -> HvmScope.isHvmHost(h) && (master || Tenancy.mayView(account, Safe.id { h.account?.id })) }
			.sort { ComputeServer h -> Safe.str { h.name } ?: '' }
	}

	Map read(ComputeServerGroup cluster, Account account) {
		long t0 = System.currentTimeMillis()
		boolean master = Tenancy.isMaster(account)
		Map<String, Long> steps = [:]
		long mark = t0
		Closure lap = { String name -> long n = System.currentTimeMillis(); steps[name] = n - mark; mark = n }

		List<ComputeServer> hosts = hosts(cluster, account)
		lap('hosts')
		Map<Long, List<ComputeServerInterface>> hostIfaces = [:]
		int hostGets = 0
		hosts.each { ComputeServer h ->
			List<ComputeServerInterface> l = (Safe.get { h.interfaces } ?: []) as List
			if (l.isEmpty()) {
				hostGets++
				l = (Safe.get { morpheus.services.computeServer.get(h.id)?.interfaces } ?: []) as List
			}
			hostIfaces[h.id] = l
		}
		lap('hostInterfaces')

		List<Long> hostIds = hosts.collect { it.id }
		List<Long> vmIds = []
		if (hostIds) {
			vmIds = (morpheus.services.computeServer.listIdentityProjections(new DataQuery().withFilter('parentServer.id', 'in', hostIds)) ?: [])
				.collect { p -> Safe.id { p.id } }.findAll { it != null && !(it in hostIds) } as List<Long>
		}
		int vmCount = vmIds.size()
		boolean truncated = vmCount > MAX_VMS
		if (truncated) vmIds = vmIds.sort().subList(0, MAX_VMS)
		lap('vmIds')
		List<ComputeServer> vms = []
		vmIds.collate(BATCH).each { List<Long> chunk -> vms.addAll((morpheus.services.computeServer.listById(chunk) ?: []) as List<ComputeServer>) }
		lap('vmRecords')
		int hiddenVms = 0
		if (!master) {
			int before = vms.size()
			vms = vms.findAll { ComputeServer v -> Tenancy.mayView(account, Safe.id { v.account?.id }) }
			hiddenVms = before - vms.size()
		}
		vms = vms.sort { ComputeServer v -> Safe.str { v.name } ?: '' }
		Map<Long, List<ComputeServerInterface>> vmIfaces = [:]
		int vmGets = 0
		vms.each { ComputeServer v ->
			List<ComputeServerInterface> l = (Safe.get { v.interfaces } ?: []) as List
			if (l.isEmpty() && vmGets < 50) {
				vmGets++
				l = (Safe.get { morpheus.services.computeServer.get(v.id)?.interfaces } ?: []) as List
			}
			vmIfaces[v.id] = l
		}
		lap('vmInterfaces')

		// Networks: those in the cluster's cloud, plus any a NIC points at that the cloud list missed.
		Map<Long, Network> networks = [:]
		Long cloudId = Safe.id { cluster.cloud?.id } ?: Safe.id { cluster.zone?.id }
		if (cloudId != null) {
			(Safe.get { morpheus.services.network.list(new DataQuery().withFilter('cloud.id', cloudId)) } ?: []).each { Network n -> networks[n.id] = n }
		}
		Set<Long> referenced = ((hostIfaces.values() + vmIfaces.values()).flatten() as List<ComputeServerInterface>)
			.collect { ComputeServerInterface i -> Safe.id { i.network?.id } }.findAll { it != null } as Set<Long>
		List<Long> missing = referenced.findAll { !networks.containsKey(it) } as List<Long>
		if (missing) {
			(Safe.get { morpheus.services.network.listById(missing) } ?: []).each { Network n -> networks[n.id] = n }
		}
		if (!master) {
			// Fail closed: a network whose owner can't be read is not shown to a tenant user.
			networks = networks.findAll { Long k, Network n -> Long o = Safe.id { n.owner?.id }; o != null && Tenancy.mayView(account, o) }
		}
		lap('networks')

		Map vs = virtualSwitches(cluster)
		lap('virtualSwitches')

		Map out = [
			cluster        : [id: cluster.id, name: Safe.str { cluster.name }],
			hosts          : hosts.collect { ComputeServer h -> host(h, hostIfaces[h.id], networks) },
			networks       : networks.values().sort { a, b -> ((a.vlanId ?: -1) as Integer) <=> ((b.vlanId ?: -1) as Integer) ?: (a.name ?: '') <=> (b.name ?: '') }.collect { network(it) },
			virtualSwitches: vs.switches,
			virtualSwitchesAvailable: vs.available,
			vms            : vms.collect { ComputeServer v -> vm(v, vmIfaces[v.id], networks) },
			truncated      : truncated,
			readAt         : System.currentTimeMillis(),
		]
		if (!master && hiddenVms > 0) out.someVmsHidden = true
		log.info("hvm-network: inventory for cluster ${cluster.id}: ${vmCount} VMs, ${hostGets} host and ${vmGets} VM interface loads, steps ${steps}, ${System.currentTimeMillis() - t0} ms")
		return out
	}

	/**
	 * HVM virtual switches of the cluster, with their segments (traffic type, VLAN, host IP) and per-host uplinks (NICs).
	 * The services exist from Plugin API 1.5.0 (Morpheus 9.1), under {@code services.network.virtualSwitch} (confirmed on
	 * 9.1.0.1). They are reached dynamically, so a manager without them gives a clear answer instead of a load failure.
	 * The switch's bridgeName matches the Network's bridgeName, which ties each VLAN (network) to its
	 * switch and so to the uplink NICs on every host. Switches belong to the cluster, so they follow the cluster's
	 * tenant check.
	 */
	Map virtualSwitches(ComputeServerGroup cluster) {
		def svc = Safe.get { morpheus.services.network.virtualSwitch }
		if (svc == null) svc = Safe.get { morpheus.services.virtualSwitch }
		if (svc == null) return [available: false, api: 'missing (needs Morpheus 9.1, Plugin API 1.5.0)', switches: []]
		try {
			List switches = svc.list(new DataQuery().withFilter('serverGroup.id', cluster.id)) ?: []
			List ids = switches.collect { it.id }
			List segments = ids ? (svc.segment.list(new DataQuery().withFilter('virtualSwitch.id', 'in', ids)) ?: []) : []
			List uplinks = ids ? (svc.uplink.list(new DataQuery().withFilter('virtualSwitch.id', 'in', ids)) ?: []) : []
			List out = switches.sort { a, b -> (Safe.str { a.name } ?: '') <=> (Safe.str { b.name } ?: '') }.collect { sw ->
				Long sid = Safe.id { sw.id }
				[id: sid, name: Safe.str { sw.name }, baseType: Safe.str { sw.baseType }, bondMode: Safe.str { sw.bondMode },
				 bridgeMode: Safe.str { sw.bridgeMode }, bridgeName: Safe.str { sw.bridgeName }, uplinkName: Safe.str { sw.uplinkName },
				 mtu: Safe.get { sw.mtu }, status: Safe.str { sw.status }, lacpRate: Safe.str { sw.lacpRate },
				 transmitHashPolicy: Safe.str { sw.transmitHashPolicy },
				 segments: segments.findAll { seg -> Safe.id { seg.virtualSwitch?.id } == sid }.collect { seg ->
					 [trafficType: Safe.str { seg.trafficType }, vlanId: Safe.get { seg.vlanId }, interfaceName: Safe.str { seg.interfaceName },
					  ipAddress: Safe.str { seg.ipAddress }, mtu: Safe.get { seg.mtu }, ovsBridge: Safe.str { seg.ovsBridge }, status: Safe.str { seg.status }]
				 },
				 uplinks: uplinks.findAll { u -> Safe.id { u.virtualSwitch?.id } == sid }.collect { u ->
					 [serverId: Safe.id { u.server?.id }, nic1: Safe.str { u.nic1 }, nic2: Safe.str { u.nic2 }, syncStatus: Safe.str { u.syncStatus }]
				 }]
			}
			return [available: true, api: 'available', switches: out]
		} catch (Throwable e) {
			log.info("hvm-network: virtual switch read failed: ${e}")
			return [available: false, api: 'read failed (see the Morpheus log)', switches: []]
		}
	}

	static Map host(ComputeServer h, List<ComputeServerInterface> ifaces, Map<Long, Network> networks) {
		return [
			id        : h.id,
			name      : Safe.str { h.name },
			status    : Safe.str { h.status },
			powerState: Safe.str { h.powerState },
			internalIp: Safe.str { h.internalIp },
			interfaces: (ifaces ?: []).collect { nic(it, networks) }.sort { it.name ?: '' },
		]
	}

	static Map vm(ComputeServer v, List<ComputeServerInterface> ifaces, Map<Long, Network> networks) {
		return [
			id        : v.id,
			name      : Safe.str { v.name },
			hostId    : Safe.id { v.parentServer?.id },
			powerState: Safe.str { v.powerState },
			nics      : (ifaces ?: []).collect { nic(it, networks) }.sort { a, b -> ((a.displayOrder ?: 0) as Integer) <=> ((b.displayOrder ?: 0) as Integer) ?: (a.name ?: '') <=> (b.name ?: '') },
		]
	}

	/** A NIC. When its network is not in {@code networks} (hidden or unknown), no network id, name or VLAN is given. */
	static Map nic(ComputeServerInterface i, Map<Long, Network> networks) {
		Long netId = Safe.id { i.network?.id }
		Network n = netId != null ? networks[netId] : null
		return [
			name        : Safe.str { i.name },
			type        : Safe.str { i.type?.code },
			mac         : Safe.str { i.macAddress },
			ip          : Safe.str { i.ipAddress } ?: Safe.str { i.publicIpAddress },
			displayOrder: Safe.get { i.displayOrder },
			networkId   : n ? netId : null,
			networkName : n ? (Safe.str { n.displayName } ?: Safe.str { n.name }) : null,
			vlanId      : n ? Safe.get { n.vlanId } : null,
		]
	}

	static Map network(Network n) {
		return [
			id             : n.id,
			name           : Safe.str { n.displayName } ?: Safe.str { n.name },
			vlanId         : Safe.get { n.vlanId },
			type           : Safe.str { n.type?.code },
			bridgeName     : Safe.str { n.bridgeName },
			vswitchName    : Safe.str { n.vswitchName },
			cidr           : Safe.str { n.cidr },
		]
	}
}
