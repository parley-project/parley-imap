package us.bringardner.parley.imap.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import us.bringardner.parley.core.setting.SettingDescriptor;
import us.bringardner.parley.core.setting.SettingProblem;

/** What a new installation is offered, and that the server accepts it. The server is never started. */
public class TestSuggestedPorts {

	@Test
	void theSuggestedValuesAreTheUsualPortsAndAreAccepted() {
		ImapServer server = new ImapServer();
		Map<String, String> suggested = new TreeMap<>();
		Map<String, String> values = new TreeMap<>();
		for (SettingDescriptor d : server.getSettingDescriptors()) {
			if (d.getSuggestedValue() != null) {
				suggested.put(d.getKey(), d.getSuggestedValue());
				values.put(server.propertyName(d.getKey()), d.getSuggestedValue());
			}
		}
		assertEquals(Map.of("port", "993", "secure", "true", "requireTls", "true"), suggested);
		for (SettingProblem p : server.validateSettings(values)) {
			if (!values.containsKey(p.getKey())) {
				continue; // another setting the server still needs, such as a host name
			}
			// no key store is set here, which is the one thing these ports still need
			assertTrue(p.getMessage().contains("TLS") || p.getMessage().toLowerCase().contains("key store"), p.getKey() + ": " + p.getMessage());
		}
	}
}
