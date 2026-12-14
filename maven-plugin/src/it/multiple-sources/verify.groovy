def log = new File(basedir, 'build.log').text

['authenticate', 'check'].each { method ->
	def local = "de.example.AbstractAuthenticator#${method}(String)"
	assert log.contains("[INFO] UNCHANGED ${local} from org.keycloak.it.JwtAuthenticator#authenticate(String)")
	assert log.contains("[ERROR] CHANGED ${local} from org.keycloak.it.SecretAuthenticator#authenticate(String)")

	def dir = new File(basedir, 'target/copied-code')
	def diff = new File(dir, "${local}@SecretAuthenticator#authenticate(String).diff")
	assert diff.isFile()
	assert diff.text.startsWith('--- org.keycloak:it-fake-upstream:1.0')
	assert diff.text.contains('+    return client != null && !client.isBlank() && client.startsWith("secret:");')
	assert !new File(dir, "${local}@JwtAuthenticator#authenticate(String).diff").exists()
}
assert log.contains('upstream org.keycloak:it-fake-upstream org.keycloak.it.SecretAuthenticator#authenticate(String) 1.0 -> 2.0')
assert log.contains('2 copied code element(s) need attention')
assert new File(basedir, 'target/copied-code').listFiles().length == 2
