package de.example;

import dasniko.copiedcode.CopiedFrom;
import dasniko.copiedcode.CopiedFromKeycloak;

/**
 * Combines two almost identical upstream methods into one; JwtAuthenticator is UNCHANGED, SecretAuthenticator CHANGED.
 */
public abstract class AbstractAuthenticator {

	// repeated and mixed annotations, the upstream member is derived from the local signature
	@CopiedFromKeycloak(source = "org.keycloak.it.JwtAuthenticator", version = "1.0", modified = true, changes = "prefix as parameter")
	@CopiedFrom(artifact = "org.keycloak:it-fake-upstream", source = "org.keycloak.it.SecretAuthenticator", version = "1.0",
		modified = true, changes = "prefix as parameter")
	public boolean authenticate(String client) {
		return client != null && client.startsWith(prefix());
	}

	// the same in the explicit container notation
	@CopiedFromKeycloak.List({
		@CopiedFromKeycloak(source = "org.keycloak.it.JwtAuthenticator#authenticate(String)", version = "1.0", modified = true),
		@CopiedFromKeycloak(source = "org.keycloak.it.SecretAuthenticator#authenticate(String)", version = "1.0", modified = true)
	})
	public boolean check(String client) {
		return authenticate(client);
	}

	protected abstract String prefix();
}
