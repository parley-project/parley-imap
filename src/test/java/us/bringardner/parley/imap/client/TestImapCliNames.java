package us.bringardner.parley.imap.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The name ImapCli saves a part under when the message names it: never a path from the sender. */
public class TestImapCliNames {

	@Test
	public void nameOfCutsAtEitherSeparator() {
		assertEquals("report.pdf", ImapCli.nameOf("report.pdf"));
		assertEquals("passwd", ImapCli.nameOf("/etc/passwd"));
		assertEquals("evil.exe", ImapCli.nameOf("C:\\Windows\\evil.exe"));
		assertEquals("x", ImapCli.nameOf("..\\..\\x"));
		assertEquals("x", ImapCli.nameOf("../../x"));
		assertEquals("x", ImapCli.nameOf("a/b\\x"));
		assertEquals("dir", ImapCli.nameOf("/some/dir/"));
		assertEquals("", ImapCli.nameOf("/"));
		assertEquals("", ImapCli.nameOf(""));
	}
}
