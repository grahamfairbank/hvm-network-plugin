package io.github.grahamfairbank.hvmnetwork

/** Model getters can throw on lazy or shallow objects inside Morpheus; these read them without failing. */
class Safe {
	static Object get(Closure c) {
		try { return c.call() } catch (Throwable ignored) { return null }
	}

	static String str(Closure c) {
		Object v = get(c)
		return v == null ? null : v.toString()
	}

	static Long id(Closure c) {
		Object v = get(c)
		if (v == null) return null
		if (v instanceof Number) return ((Number) v).longValue()
		String s = v.toString()
		return (s ==~ /\d{1,18}/) ? Long.valueOf(s) : null
	}
}
