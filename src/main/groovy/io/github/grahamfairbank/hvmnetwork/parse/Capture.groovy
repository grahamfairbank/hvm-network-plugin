package io.github.grahamfairbank.hvmnetwork.parse

import groovy.transform.CompileStatic

/** Result of a short tcpdump capture for LLDP or CDP: whether anything was heard and how many frames. */
@CompileStatic
class Capture {
	Integer captured
	Integer receivedByFilter
	boolean timedOut

	static Capture parse(String text, Integer exitCode) {
		Capture c = new Capture()
		def m = (text ?: '') =~ /(\d+) packets? captured/
		if (m.find()) c.captured = Integer.valueOf(m.group(1))
		def r = (text ?: '') =~ /(\d+) packets? received by filter/
		if (r.find()) c.receivedByFilter = Integer.valueOf(r.group(1))
		c.timedOut = exitCode == 124
		return c
	}

	boolean heard() { (captured ?: 0) > 0 }
}
