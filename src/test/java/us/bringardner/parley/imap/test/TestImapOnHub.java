package us.bringardner.parley.imap.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import us.bringardner.parley.core.setting.SettingDescriptor;
import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.imap.server.ImapServer;
import us.bringardner.parley.logging.testing.ErrorsExpected;
import us.bringardner.parley.net.ServerTestSupport;
import us.bringardner.parley.net.server.ParleyServer;

/**
 * ImapServer as a ParleyServer: a program that configures servers can find it and give it its settings, and the hub
 * keeps what STARTTLS and the login time limit promise.
 */
@ErrorsExpected
public class TestImapOnHub {

	@TempDir
	File dir;

	@Test
	public void theServerCanBeFoundAndConfigured() {
		assertTrue(ServiceLoader.load(ParleyServer.class).stream().anyMatch(p -> p.type() == ImapServer.class));
		ImapServer s = new ImapServer(0, ImapServer.IMAP_NAME, false);
		List<String> keys = s.getSettingDescriptors().stream().map(SettingDescriptor::getKey).collect(Collectors.toList());
		assertEquals(List.of(), keys.stream().filter(k -> keys.indexOf(k) != keys.lastIndexOf(k)).collect(Collectors.toList()));
		for (String key : new String[] { "dataStore", "sharedStore", "serverId", "requireTls", "maxIdleTime", "maxMessageSize", "defaultMailboxes" }) {
			assertTrue(keys.contains(key), key + " in " + keys);
		}

		Map<String, String> values = new LinkedHashMap<>();
		values.put(s.getPropertyPrefix() + ".dataStore", new File(dir, "mail").getPath());
		values.put(s.getPropertyPrefix() + ".maxMessageSize", "1234");
		values.put(s.getPropertyPrefix() + ".defaultMailboxes", "false");
		values.put(s.getPropertyPrefix() + ".requireTls", "true");
		assertEquals(List.of(), s.validateSettings(values));
		s.applySettings(values);
		assertEquals(1234, s.getAppendLimit());
		assertFalse(s.isCreateDefaultMailboxes());
		assertTrue(s.isRequireTls());
	}

	/** RFC 9051 section 11.1: what a client sends behind STARTTLS in clear text is never acted on. */
	@Test
	public void aCommandSentAheadOfTlsIsNotAnswered() throws Exception {
		File keyStore = new File(dir, "keys.p12");
		ServerTestSupport.writeKeystore(FileSource.of(keyStore));
		ImapServer s = new ImapServer(0, ImapServer.IMAP_NAME, false);
		s.setKeyStoreFileName(keyStore.getPath());
		s.setKeyStorePassword(ServerTestSupport.KEYSTORE_PASSWORD);
		s.setKeyStoreType("PKCS12");
		s.setMaildropRoot(FileSource.of(new File(dir, "mail")));
		s.startAndWait(10000);
		try (Socket socket = new Socket("127.0.0.1", s.getLocalPort())) {
			socket.setSoTimeout(5000);
			BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
			assertTrue(in.readLine().startsWith("* OK"));
			socket.getOutputStream().write("a STARTTLS\r\nb NOOP\r\n".getBytes(StandardCharsets.US_ASCII));
			assertTrue(in.readLine().startsWith("a OK"));
			StringBuilder rest = new StringBuilder();
			try {
				for (int c = in.read(); c >= 0; c = in.read()) {
					rest.append((char) c);
				}
			} catch (IOException e) {
				// the server dropped a connection whose "handshake" was a command
			}
			assertFalse(rest.toString().contains("b OK"), rest.toString());
		} finally {
			s.stop();
		}
	}

	@Test
	public void aClientThatDoesNotLogInIsDisconnected() throws Exception {
		ImapServer s = new ImapServer(0, ImapServer.IMAP_NAME, false);
		s.setMaildropRoot(FileSource.of(new File(dir, "mail")));
		s.setLoginTimeLimit(500);
		s.startAndWait(10000);
		try (Socket socket = new Socket("127.0.0.1", s.getLocalPort())) {
			socket.setSoTimeout(10000);
			BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
			assertTrue(in.readLine().startsWith("* OK"));
			while (in.readLine() != null) {
				// a BYE, then the end; a connection left open would time out the read
			}
		} finally {
			s.stop();
		}
	}
}
