package org.keycloak.it;

public class SecretAuthenticator {

	public boolean authenticate(String client) {
		return client != null && !client.isBlank() && client.startsWith("secret:");
	}
}
