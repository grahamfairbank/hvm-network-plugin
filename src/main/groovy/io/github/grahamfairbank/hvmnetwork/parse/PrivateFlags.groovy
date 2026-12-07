package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/**
 * ethtool --show-priv-flags <port>: adapter firmware flags, read only. The one the page explains is the adapter
 * firmware LLDP agent: on Intel i40e/ice adapters it is on unless "disable-fw-lldp" is on, and while on it consumes
 * LLDP frames in firmware, so the host cannot hear the switch.
 */
@CompileStatic
class PrivateFlags {
	Map<String, Boolean> flags = new LinkedHashMap<>()

	static PrivateFlags parse(String text) {
		PrivateFlags p = new PrivateFlags()
		KeyValue.pairs(text).each { List<String> kv ->
			if (kv[0].startsWith('Private flags for')) return
			if (kv[1] == 'on' || kv[1] == 'off') p.flags.put(kv[0], kv[1] == 'on')
		}
		return p
	}

	/** True: firmware LLDP agent on; false: off; null: the adapter has no such flag. */
	Boolean firmwareLldpAgentOn() {
		if (flags.containsKey('disable-fw-lldp')) return !flags['disable-fw-lldp']
		if (flags.containsKey('fw-lldp-agent')) return flags['fw-lldp-agent'] // ice adapters
		return null
	}
}
