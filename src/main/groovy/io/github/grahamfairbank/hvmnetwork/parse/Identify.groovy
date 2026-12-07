package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** ethtool --identify result: did the adapter accept the request to blink its port light? */
@CompileStatic
class Identify {
	static boolean supported(String output, Integer exitCode) {
		String o = (output ?: '').toLowerCase()
		if (o.contains('operation not supported') || o.contains('cannot identify')) return false
		return exitCode == null || exitCode == 0 || exitCode == 124
	}
}
