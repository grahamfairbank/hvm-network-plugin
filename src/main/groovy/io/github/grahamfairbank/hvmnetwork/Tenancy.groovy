package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.model.Account

/** Tenant scoping: the user's tenant owns the object, or the user is in the master tenant. */
class Tenancy {
	static boolean isMaster(Account account) {
		return Safe.get { account?.masterAccount } == true
	}

	static boolean mayView(Account account, Long ownerId) {
		if (isMaster(account)) return true
		Long mine = Safe.id { account?.id }
		return mine != null && ownerId != null && mine == ownerId
	}
}
