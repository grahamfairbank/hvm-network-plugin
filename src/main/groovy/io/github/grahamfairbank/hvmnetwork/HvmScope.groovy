package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.model.ComputeServer
import com.morpheusdata.model.ComputeServerGroup

/** Which clusters and servers are HVM, by type code (same rule as the owner's other HVM plugins). */
class HvmScope {
	static final Set<String> HOST_TYPES = Collections.unmodifiableSet(['mvmHost', 'kvmHost'] as Set<String>)
	static final java.util.regex.Pattern NON_HVM_CLUSTER = ~/(?i)kube|docker|eks|aks|gke|openshift|swarm|rancher/

	/** For the tab's show(): from the cluster as given, no service call. No type at all may still be HVM. */
	static boolean maybeHvmCluster(ComputeServerGroup cluster) {
		if (cluster == null) return false
		String code = Safe.str { cluster.type?.code }
		return code == null || !NON_HVM_CLUSTER.matcher(code).find()
	}

	static String typeCode(ComputeServer server) {
		return Safe.str { server?.computeServerType?.code } ?: Safe.str { server?.computeServerTypeCode }
	}

	static boolean isHvmHost(ComputeServer server) {
		return typeCode(server) in HOST_TYPES
	}

	/**
	 * HVM VMs. Managed: 'morpheusVm' and 'morpheusWindowsVm' (seen on 9.0.1 and 9.1; 'mvmVm' kept as a fallback).
	 * Discovered but unmanaged: 'kvmUnmanaged'.
	 */
	static final Set<String> VM_TYPES = Collections.unmodifiableSet(['morpheusVm', 'morpheusWindowsVm', 'mvmVm', 'kvmUnmanaged'] as Set<String>)

	/**
	 * For the server tab's show(): from the server as given, no service call. True for an HVM VM type, for no type at
	 * all (a shallow server; the tab then says "not on an HVM host" if so), and for another unmanaged type unless its
	 * host is known not to be HVM. Same rule as the owner's VM Tune-Up plugin.
	 */
	static boolean maybeHvmVm(ComputeServer server) {
		if (server == null || isHvmHost(server)) return false
		String code = typeCode(server)
		if (code == null || code in VM_TYPES) return true
		if (code.startsWith('unmanaged')) {
			String host = Safe.str { server.parentServer?.computeServerTypeCode }
			return host == null || host in HOST_TYPES
		}
		return false
	}
}
