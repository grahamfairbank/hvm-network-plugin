package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** One upstream neighbor heard on a port, from whichever source heard it. A port can have several. */
@CompileStatic
class Neighbor {
	/** The local port it was heard on. */
	String port
	/** lldp-daemon, listener or capture. */
	String source
	/** LLDP or CDP (as the source reports it). */
	String protocol
	String systemName
	String systemDescription
	String chassisId
	String chassisIdType
	String portId
	String portIdType
	String portDescription
	List<String> mgmtAddresses = []
	/** Enabled capabilities, e.g. Bridge, Router. */
	List<String> capabilities = []
	/** How long the daemon has known it, as the daemon writes it ("20 days, 18:51:26"). */
	String age
	Integer ttlSeconds
	/** 802.1Q VLANs the neighbor announced on this port, when it does (switches often do). */
	List<Integer> vlans = []
	Integer pvid

	Map toMap() {
		[port: port, source: source, protocol: protocol, systemName: systemName, systemDescription: systemDescription,
		 chassisId: chassisId, chassisIdType: chassisIdType, portId: portId, portIdType: portIdType,
		 portDescription: portDescription, mgmtAddresses: mgmtAddresses, capabilities: capabilities, age: age,
		 ttlSeconds: ttlSeconds, vlans: vlans, pvid: pvid]
	}
}
