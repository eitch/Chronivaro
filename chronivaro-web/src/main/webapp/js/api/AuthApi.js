import Rest from '../utils/Rest.js';

export default class AuthApi {
	static session = null;
	static oidcEnabled = false;
	static oidcProviderId = null;

	static async login(username, password) {
		if (!Rest.csrfToken) {
			await this.bootstrap();
		}
		password = btoa(password);
		const result = await Rest.post('rest/chronivaro/v1/browser-session/login', {
			username,
			password
		});
		this.setSession(result);
		return result;
	}

	static async bootstrap() {
		this.clearLegacyCredentials();
		Rest.setCsrfToken(null);
		const session = await Rest.get('rest/chronivaro/v1/browser-session');
		Rest.setCsrfToken(session.csrfToken || null);
		this.session = session.authenticated ? session : null;
		this.oidcEnabled = session.oidcEnabled === true;
		this.oidcProviderId = this.oidcEnabled ? session.oidcProviderId || null : null;
		return session;
	}

	static async startOidcLogin() {
		if (!Rest.csrfToken) {
			await this.bootstrap();
		}
		return await Rest.post('rest/strolch/oidc/login', null);
	}

	static setSession(session) {
		Rest.setCsrfToken(session?.csrfToken || null);
		this.session = session?.authenticated ? session : null;
	}

	static async completeRegistration(username, challenge, password) {
		return await Rest.post('rest/chronivaro/v1/complete-registration', {
			username,
			challenge,
			password
		});
	}

	static async changePassword(newPassword) {
		const userId = this.getUserId();
		if (!userId) {
			throw new Error('User not logged in');
		}
		const password = btoa(newPassword);
		return await Rest.put(`rest/strolch/privilege/users/${encodeURIComponent(userId)}/password`, {
			password
		});
	}

	static async updateLanguage(language) {
		if (!this.isLoggedIn()) {
			return;
		}
		try {
			await Rest.post('rest/chronivaro/v1/auth/language', {
				language
			});
			this.session.locale = language;
		} catch (err) {
			console.warn('Could not persist language to backend', err);
		}
	}

	static async setLanguage(language) {
		return await this.updateLanguage(language);
	}

	static async logout() {
		if (this.isLoggedIn() && Rest.csrfToken) {
			try {
				const response = await Rest.post('rest/chronivaro/v1/browser-session/logout', {});
				Rest.setCsrfToken(response?.csrfToken || null);
			} catch (err) {
				console.warn('Could not revoke browser session on the server', err);
			}
		}
		this.clearLocalSession();
	}

	static clearLocalSession() {
		this.session = null;
		Rest.setCsrfToken(null);
		this.clearLegacyCredentials();
	}

	static clearLegacyCredentials() {
		try {
			for (const key of ['authToken', 'roles', 'userLocale', 'username', 'userId', 'firstname', 'lastname']) {
				localStorage.removeItem(key);
			}
		} catch (err) {
			console.warn('Could not clear legacy browser credentials', err);
		}
		const cookiePath = new URL('.', window.location.href).pathname;
		for (const path of new Set(['/', cookiePath])) {
			document.cookie = `strolch.authorization=; Max-Age=0; Path=${path}; SameSite=Strict`;
			document.cookie = `strolch.authorization.expirationDate=; Max-Age=0; Path=${path}; SameSite=Strict`;
			document.cookie = `strolch.authorization=; Max-Age=0; Path=${path}; Domain=${window.location.hostname}; SameSite=Strict`;
			document.cookie = `strolch.authorization.expirationDate=; Max-Age=0; Path=${path}; Domain=${window.location.hostname}; SameSite=Strict`;
		}
	}

	static isLoggedIn() {
		return this.session?.authenticated === true;
	}

	static isOidcEnabled() {
		return this.oidcEnabled;
	}

	static getOidcProviderId() {
		return this.oidcProviderId;
	}

	static getRoles() {
		return this.session?.roles || [];
	}

	static getUserLocale() {
		return this.session?.locale || null;
	}

	static getUsername() {
		return this.session?.username || '';
	}

	static getUserId() {
		return this.session?.userId || this.getUsername();
	}

	static getFirstname() {
		return this.session?.firstname || '';
	}

	static getLastname() {
		return this.session?.lastname || '';
	}

	static getFullName() {
		const first = this.getFirstname().trim();
		const last = this.getLastname().trim();
		if (first && last) return `${first} ${last}`;
		return first || last || '';
	}

	static getUser() {
		return {
			userId: this.getUserId(),
			username: this.getUsername(),
			firstname: this.getFirstname(),
			lastname: this.getLastname(),
			fullName: this.getFullName(),
			roles: this.getRoles()
		};
	}

	static hasRole(role) {
		return this.getRoles().includes(role);
	}
}
