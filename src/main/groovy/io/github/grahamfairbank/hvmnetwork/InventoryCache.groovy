package io.github.grahamfairbank.hvmnetwork

import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeoutException

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Inventory results per (cluster, tenant view): fresh for {@link #TTL_MS}, then served while one read replaces them. Inventory is
 * slow to read through the Plugin API (see {@link Inventory}), so repeat views and many users cost one read.
 */
class InventoryCache {
	static final long TTL_MS = 60_000L
	static final long MAX_STALE_MS = 15 * 60_000L
	static final int MAX_ENTRIES = 200

	final Map<String, Map> done = new ConcurrentHashMap<>()
	final Map<String, CompletableFuture<Map>> inFlight = new ConcurrentHashMap<>()
	Closure<Long> clock = { System.currentTimeMillis() }
	/** Two threads for the whole plugin: inventory reads queue behind each other rather than load the manager. */
	final ExecutorService pool

	InventoryCache() {
		AtomicInteger n = new AtomicInteger()
		ThreadFactory tf = { Runnable r -> Thread t = new Thread(r, "hvm-network-inventory-${n.incrementAndGet()}"); t.daemon = true; t } as ThreadFactory
		ThreadPoolExecutor p = new ThreadPoolExecutor(2, 2, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(64), tf)
		p.allowCoreThreadTimeOut(true)
		pool = p
	}

	/** The key: the cluster and whose view it is (master tenant sees all; a tenant sees its own). */
	static String key(Long clusterId, boolean master, Long accountId) {
		return "${clusterId}:${master ? 'master' : accountId}".toString()
	}

	/**
	 * The inventory for a key. A cached result younger than {@link #TTL_MS} is returned as is. An older one, up to
	 * {@link #MAX_STALE_MS}, is returned at once while one background read replaces it, because reading a cluster's
	 * VMs through the Plugin API can take minutes (about 1 s per VM on a busy manager). The page shows the
	 * inventory's age. {@code fresh} (Read hosts again) waits up to waitMs for a new read, then falls back to the
	 * cached result. With nothing usable cached it waits up to waitMs and throws TimeoutException after that.
	 */
	Map get(String key, boolean fresh, long waitMs, Closure<Map> read) {
		Map hit = done.get(key)
		long now = clock.call()
		long age = hit != null ? now - (hit.readAt as Long) : Long.MAX_VALUE
		if (age < (fresh ? 10_000L : TTL_MS)) return hit
		CompletableFuture<Map> f = start(key, read)
		if (hit != null && age < MAX_STALE_MS && !fresh) return hit
		try {
			return f.get(waitMs, TimeUnit.MILLISECONDS)
		} catch (TimeoutException e) {
			if (hit != null && age < MAX_STALE_MS) return hit
			throw e
		}
	}

	/**
	 * The read in flight for this key, or a new one. The read stores its result before it completes the future, so
	 * a caller that sees the future done also finds the result cached.
	 */
	CompletableFuture<Map> start(String key, Closure<Map> read) {
		CompletableFuture<Map> f = inFlight.get(key)
		if (f != null) return f
		CompletableFuture<Map> nf = new CompletableFuture<>()
		f = inFlight.putIfAbsent(key, nf)
		if (f != null) return f
		try {
			pool.execute {
				try {
					Map r = read.call()
					if (r != null) {
						if (done.size() >= MAX_ENTRIES) done.clear()
						done.put(key, r)
					}
					inFlight.remove(key, nf)
					nf.complete(r)
				} catch (Throwable t) {
					inFlight.remove(key, nf)
					nf.completeExceptionally(t)
				}
			}
		} catch (RejectedExecutionException e) {
			inFlight.remove(key, nf)
			nf.completeExceptionally(e)
		}
		return nf
	}

	void clear() {
		done.clear()
	}

	void shutdown() {
		try { pool.shutdownNow() } catch (Throwable ignored) {}
		done.clear()
		inFlight.clear()
	}
}
