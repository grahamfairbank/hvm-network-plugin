package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** ethtool -i <port>: driver, its version, adapter firmware and bus address. */
@CompileStatic
class DriverInfo {
	String driver
	String version
	String firmware
	String busInfo

	static DriverInfo parse(String text) {
		Map<String, String> m = KeyValue.first(text)
		return new DriverInfo(driver: m['driver'] ?: null, version: m['version'] ?: null,
			firmware: m['firmware-version'] ?: null, busInfo: m['bus-info'] ?: null)
	}

	Map toMap() { [driver: driver, version: version, firmware: firmware, busInfo: busInfo] }
}
