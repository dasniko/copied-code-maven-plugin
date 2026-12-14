package org.keycloak.it;

public class JwtAuthenticator {

	public boolean authenticate(String client) {
		return client != null && client.startsWith("jwt:");
	}
}
