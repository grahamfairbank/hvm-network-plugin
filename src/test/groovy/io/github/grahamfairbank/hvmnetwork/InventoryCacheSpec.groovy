package io.github.grahamfairbank.hvmnetwork

import spock.lang.Specification
import spock.lang.Timeout

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

class InventoryCacheSpec extends Specification {

	long now = 1_000_000L
	AtomicInteger reads = new AtomicInteger()
	CountDownLatch gate = new CountDownLatch(0)
	InventoryCache cache = new InventoryCache(clock: { now })
	Closure<Map> read = { -> gate.await(10, TimeUnit.SECONDS); [n: reads.incrementAndGet(), readAt: now] }

	def cleanup() { cache.shutdown() }

	@Timeout(10)
	def "a cold read waits, and gives up after the wait with nothing cached"() {
		given:
		gate = new CountDownLatch(1)

		when:
		cache.get('k', false, 200L, read)

		then:
		thrown(TimeoutException)

		when:
		gate.countDown()
		Map r = cache.get('k', false, 5_000L, read)

		then: 'the same read in flight finished it'
		r.n == 1
		reads.get() == 1
	}

	@Timeout(10)
	def "an inventory older than the TTL is served at once while one background read replaces it"() {
		given:
		cache.get('k', false, 5_000L, read)
		now += InventoryCache.TTL_MS + 1
		gate = new CountDownLatch(1)

		when: 'two views while the slow read runs'
		Map a = cache.get('k', false, 5_000L, read)
		Map b = cache.get('k', false, 5_000L, read)

		then:
		a.n == 1 && b.n == 1

		when:
		gate.countDown()
		long end = System.currentTimeMillis() + 5_000L
		while (cache.done.k.n != 2 && System.currentTimeMillis() < end) Thread.sleep(10)

		then:
		cache.get('k', false, 5_000L, read).n == 2
		reads.get() == 2
	}

	@Timeout(10)
	def "fresh waits for a new read, then falls back to the cached one; too old is never served"() {
		given:
		cache.get('k', false, 5_000L, read)
		now += 20_000L
		gate = new CountDownLatch(1)

		expect: 'fresh, and the read is slow: the cached inventory'
		cache.get('k', true, 200L, read).n == 1

		when: 'older than the stale limit'
		now += InventoryCache.MAX_STALE_MS
		cache.get('k', false, 200L, read)

		then:
		thrown(TimeoutException)

		cleanup:
		gate.countDown()
	}
}
