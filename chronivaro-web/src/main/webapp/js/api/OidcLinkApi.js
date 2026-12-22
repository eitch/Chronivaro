import Rest from '../utils/Rest.js';

export default class OidcLinkApi {
	static async start(providerId, password) {
		return await Rest.post('rest/strolch/oidc/link/start', {providerId, password});
	}

	static async getPending() {
		return await Rest.get('rest/strolch/oidc/link/pending');
	}

	static async confirm(stageId) {
		return await Rest.post('rest/strolch/oidc/link/confirm', {stageId, confirm: true});
	}

	static async getBindings() {
		return await Rest.get('rest/strolch/oidc/link/bindings');
	}

	static async unlink(issuer, subject, password) {
		return await Rest.post('rest/strolch/oidc/link/unlink', {issuer, subject, password});
	}
}