package io.github.grahamfairbank.hvmnetwork

import com.morpheusdata.core.AbstractGlobalUIComponentProvider
import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.model.Account
import com.morpheusdata.model.User
import com.morpheusdata.views.HTMLResponse
import com.morpheusdata.views.ViewModel
import groovy.util.logging.Slf4j

/**
 * Loads hvm-network.js on every page for users with Read. The Morpheus UI can drop inline scripts in tab HTML, so the
 * script is a plugin asset included through a global UI component with the page's CSP nonce (pattern from the
 * owner's com-morpheus-plugin and vm-tuneup plugins). No service calls.
 */
@Slf4j
class HvmNetworkUiLoaderProvider extends AbstractGlobalUIComponentProvider {

	HvmNetworkPlugin plugin
	MorpheusContext morpheus

	HvmNetworkUiLoaderProvider(HvmNetworkPlugin plugin, MorpheusContext morpheus) {
		this.plugin = plugin
		this.morpheus = morpheus
	}

	@Override String getCode() { 'hvm-network-ui-loader' }
	@Override String getName() { 'HVM Network Topology script loader' }
	@Override Plugin getPlugin() { plugin }
	@Override MorpheusContext getMorpheus() { morpheus }

	@Override
	Boolean show(User user, Account account) {
		return HvmNetworkPlugin.canRead(user)
	}

	@Override
	HTMLResponse renderTemplate(User user, Account account) {
		try {
			ViewModel<Map> vm = new ViewModel<>()
			vm.object = [version: plugin?.version ?: 'dev']
			return getRenderer().renderTemplate('hbs/hvmnet-loader', vm)
		} catch (Throwable e) {
			log.warn("hvm-network: script loader failed: ${e}")
			return HTMLResponse.success('')
		}
	}
}
