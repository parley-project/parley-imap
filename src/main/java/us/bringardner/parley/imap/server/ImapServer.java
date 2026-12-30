package us.bringardner.parley.imap.server;

import us.bringardner.parley.mail.store.Maildrops;
import us.bringardner.parley.net.server.ServerMain;
import us.bringardner.parley.mail.server.AbstractMailServer;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;

import us.bringardner.parley.core.setting.SettingDescriptor;
import us.bringardner.parley.core.setting.SettingType;

import us.bringardner.parley.files.FileSource;
import us.bringardner.parley.iam.ParleyPrincipal;
import us.bringardner.parley.net.IProcessor;
import us.bringardner.parley.net.IProcessorFactory;
import us.bringardner.parley.imap.IMAP;
import us.bringardner.parley.mail.store.MailStore;
import us.bringardner.parley.mail.store.MailboxRegistry;
import us.bringardner.parley.mail.store.ShareIndex;

/**
 * An IMAP server: IMAP4rev2 (RFC 9051), also speaking IMAP4rev1 (RFC 3501) to
 * clients that don't ENABLE IMAP4rev2. Built like FtpServer in BjlNetFtp and
 * Pop3Server: an {@link ImapRequestProcessor} runs each session, with one
 * command class per IMAP command from {@link ImapCommandFactory}.
 * <p>
 * Mail is shared with Pop3Server: the mail store (the data store setting) is the same, a user's INBOX
 * is their POP3 maildrop, and the user's other mailboxes are kept under it (see
 * {@link MailStore}). Users come from the server's parley-iam user registry: one given with
 * {@code setUserRegistry}, or the class
 * {@code parley.mail.imap.authenticationProvider} names (else {@code parley.iam.registry}) (parley-net's FileUserRegistry, say). With
 * none, a login is a configuration error, not a refused login. The registry decides the
 * permissions: read is needed to log in, write to change anything; when it can't answer, the
 * client gets NO [UNAVAILABLE] (RFC 5530), never a refusal. Failed logins are counted and
 * answered late by parley-net (loginFailureDelay, maxLoginAttempts).
 * <p>
 * Each mailbox has an access control list (RFC 4314, {@link us.bringardner.parley.mail.store.MailboxAcl}):
 * SETACL, DELETEACL, GETACL, LISTRIGHTS and MYRIGHTS manage it, and every command checks the
 * rights it needs. The server's permissions are a ceiling (no WRITE: read only everywhere).
 * Mailboxes other users share are in the Other Users namespace,
 * {@code Other Users/bob@bringardner.us/Projects} ({@code Other Users/bob@bringardner.us} is
 * bob's INBOX); LIST shows one only where the user has the {@code l} right. A mail
 * administrator (ADMIN) has no special rights here.
 */
public class ImapServer extends AbstractMailServer implements IMAP {


	public static final String IMAP_NAME = "JImap";
	/** The prefix of the properties of an IMAP server (port 143, STARTTLS). */
	public static final String IMAP_PREFIX = "parley.mail.imap";
	/** The prefix of the properties of an IMAP server with implicit TLS (port 993). */
	public static final String IMAPS_PREFIX = "parley.mail.imaps";
	/** A settings file for the server's configuration (the file its main reads, or a launcher's). */
	public static final String CONFIG_PROP = IMAP_PREFIX + ".configFile";
	/** RFC 9051 section 5.4: at least 30 minutes. The default of {@code maxIdleTime}: a session idle this long is logged out. */
	public static final long DEFAULT_IMAP_MAX_IDLE_TIME = 30 * 60 * 1000L;
	public static final int DEFAULT_LOGIN_FAILURE_DELAY = 1000;
	/** Refuse LOGIN and AUTHENTICATE until STARTTLS (LOGINDISABLED); after the server's prefix. */
	public static final String REQUIRE_TLS = "requireTls";
	/** The IMAP (port 143) server's {@link #REQUIRE_TLS} */
	public static final String REQUIRE_TLS_PROP = IMAP_PREFIX + "." + REQUIRE_TLS;
	/** The largest message APPEND accepts; after the server's prefix. */
	public static final String APPEND_LIMIT = "maxMessageSize";
	/** The IMAP (port 143) server's {@link #APPEND_LIMIT} */
	public static final String APPEND_LIMIT_PROP = IMAP_PREFIX + "." + APPEND_LIMIT;
	public static final long DEFAULT_APPEND_LIMIT = 100L * 1024 * 1024;
	/** Create Sent, Drafts, Trash, Junk and Archive for a new user; after the server's prefix. */
	public static final String DEFAULT_MAILBOXES = "defaultMailboxes";
	/** The IMAP (port 143) server's {@link #DEFAULT_MAILBOXES} */
	public static final String DEFAULT_MAILBOXES_PROP = IMAP_PREFIX + "." + DEFAULT_MAILBOXES;

	// (from this server's own settings, unless the application set them: see readServerSettings)
	private volatile long appendLimit = DEFAULT_APPEND_LIMIT;
	private volatile boolean createDefaultMailboxes = true;
	private volatile boolean appendLimitSet;
	private volatile boolean createDefaultMailboxesSet;

	private final MailboxRegistry registry = MailboxRegistry.get();

	/** The session loop closes a session idle for the idle time (maxIdleTime). */
	@Override
	protected long getDefaultMaxIdleTime() {
		return DEFAULT_IMAP_MAX_IDLE_TIME;
	}

	public ImapServer(int port, String name, boolean secure) {
		super(port, name, secure ? IMAPS_PREFIX : IMAP_PREFIX, secure);
		initMe();
	}

	@Override
	protected String getSettingsFileName() {
		return "parley-imap.properties";
	}

	@Override
	protected String getSettingsFileProperty() {
		return CONFIG_PROP;
	}

	public ImapServer() {
		this(IMAP_PORT, IMAP_NAME, false);
	}

	public ImapServer(boolean secure) {
		this(secure ? IMAPS_PORT : IMAP_PORT, IMAP_NAME, secure);
	}

	public ImapServer(FileSource root, boolean secure) {
		this(secure);
		try {
			setMaildropRoot(root);
		} catch (IOException e) {
			throw new java.io.UncheckedIOException("Invalid maildrop root " + root, e);
		}
	}

	/**
	 * Run IMAP (parley.mail.imap.port, default 143) and, when there is a TLS key store, IMAP with
	 * implicit TLS (parley.mail.imaps.port, default 993) in this process until it is stopped, with
	 * parley-net's ServerMain.run: the settings are parley-imap.properties in the settings folder (or
	 * the file parley.mail.imap.configFile names) and the command line, read as system properties.
	 * Each server's store is the JMX bean us.bringardner.parley:type=MailStore,name=<its id> while it
	 * runs (MailServerMain).
	 */
	public static void main(String[] args) throws Exception {
		ServerMain.run("ImapServer", args, () -> {
			java.util.List<ServerMain.Service> ret = new java.util.ArrayList<>();
			{
				int p = IMAP.IMAP_PORT;
				ret.add(us.bringardner.parley.mail.server.MailServerMain.service(new ImapServer(p, IMAP_NAME, false), "IMAP server", "imap"));
			}
			int p = IMAP.IMAPS_PORT;
			ret.add(us.bringardner.parley.mail.server.MailServerMain.service(new ImapServer(p, IMAP_NAME, true), "IMAP server (implicit TLS)", "imaps"));
			return ret;
		});
	}



	private void initMe() {
		setName("ImapServer");
		setProcessorFactory(new IProcessorFactory() {
			@Override
			public IProcessor getProcessor() {
				ImapRequestProcessor ret = new ImapRequestProcessor();
				return ret;
			}
		});
		readServerSettings();
	}

	/** This server's own settings, read when it is made, when the start has read its file and when values are applied */
	@Override
	protected void readServerSettings() {
		String tls = setting(REQUIRE_TLS);
		if (tls != null) {
			setRequireTls(Boolean.parseBoolean(tls));
		}
		if (!appendLimitSet) {
			appendLimit = appendLimitSetting();
		}
		if (!createDefaultMailboxesSet) {
			createDefaultMailboxes = setting(DEFAULT_MAILBOXES, true);
		}
	}

	/** The largest message's size setting, or the default when it isn't set or isn't a number */
	private long appendLimitSetting() {
		try {
			return setting(APPEND_LIMIT, DEFAULT_APPEND_LIMIT);
		} catch (NumberFormatException e) {
			logError("Not a number: " + propertyName(APPEND_LIMIT) + "=" + setting(APPEND_LIMIT));
			return DEFAULT_APPEND_LIMIT;
		}
	}

	@Override
	public List<SettingDescriptor> getSettingDescriptors() {
		List<SettingDescriptor> ret = super.getSettingDescriptors();
		ret.add(SettingDescriptor.builder(APPEND_LIMIT, SettingType.WHOLE_NUMBER).section("Mail limits")
				.label("Largest message").description("The largest message APPEND accepts, in bytes.")
				.defaultValue(String.valueOf(DEFAULT_APPEND_LIMIT)).min(0)
				.setter(v -> {
					appendLimitSet = false;
					give(APPEND_LIMIT, v);
				}).getter(() -> String.valueOf(appendLimit)).build());
		ret.add(SettingDescriptor.builder(DEFAULT_MAILBOXES, SettingType.TRUE_FALSE).section("Mailboxes")
				.label("Default mailboxes").description("Make Sent, Drafts, Trash, Junk and Archive for a new user.")
				.defaultValue("true")
				.setter(v -> {
					createDefaultMailboxesSet = false;
					give(DEFAULT_MAILBOXES, v);
				}).getter(() -> String.valueOf(createDefaultMailboxes)).build());
		ret.replaceAll(d -> {
			switch (d.getKey()) {
			case PROPERTY_PORT:
				return d.withSuggestedValue(String.valueOf(IMAPS_PORT));
			case PROPERTY_SECURE:
			case PROPERTY_REQUIRE_TLS:
				return d.withSuggestedValue("true");
			case PROPERTY_LISTENERS:
				return d.withDescription("The ports listened on besides the server's own. Usual ports: " + IMAPS_PORT
						+ " (the server's own port) with TLS on, for current mail programs; " + IMAP_PORT
						+ " with TLS off and Require TLS on, only for older ones. Ports with TLS or Require TLS need a key store.");
			default:
				return d;
			}
		});
		return ret;
	}

	/** Unsaved flag changes are saved after the sessions end and while the store's locks still work. */
	@Override
	protected void releasingStore() {
		registry.saveAll();
	}

	// ------------------------------------------------------------------ mail

	public MailboxRegistry getRegistry() {
		return registry;
	}

	/**
	 * A user's INBOX directory, which follows from the user's name (see
	 * {@link Maildrops}), inside the maildrop root (the same directory Pop3Server uses).
	 */
	public FileSource getInboxDirectory(ParleyPrincipal principal) throws IOException {
		return getInboxDirectory(Maildrops.of(principal.getName()));
	}

	public FileSource getInboxDirectory(String path) throws IOException {
		ArrayDeque<String> segments = new ArrayDeque<>();
		for (String s : path.replace('\\', '/').split("/")) {
			if (s.isEmpty() || s.equals(".")) {
				continue;
			}
			if (s.equals("..")) {
				segments.pollLast();
			} else {
				segments.add(s);
			}
		}
		if (segments.isEmpty()) {
			throw new IOException("Invalid maildrop path '" + path + "'");
		}
		FileSource dir = getMaildropRoot();
		for (String s : segments) {
			dir = dir.getChild(s);
		}
		return dir;
	}

	/** The mail store of a user who logs in: made (with the default mailboxes) if it isn't there yet. */
	public MailStore getMailStore(ParleyPrincipal principal) throws IOException {
		MailStore store = openMailStore(principal);
		store.init(createDefaultMailboxes);
		return store;
	}

	/**
	 * Another user's mail store, as it is (nothing is made), for the Other Users namespace.
	 * @since 2.0.0
	 */
	public MailStore openMailStore(ParleyPrincipal principal) throws IOException {
		MailStore store = new MailStore(getInboxDirectory(principal), registry, principal.getName());
		store.setShareIndex(getShareIndex());
		return store;
	}

	/**
	 * The maildrop root's share index: which users' mailboxes are shared with whom (RFC 4314 ACLs).
	 * @since 2.0.0
	 */
	public ShareIndex getShareIndex() throws IOException {
		return new ShareIndex(getMaildropRoot(), registry);
	}

	// ------------------------------------------------------------------ settings

	public long getAppendLimit() {
		return appendLimit;
	}

	public void setAppendLimit(long appendLimit) {
		this.appendLimit = appendLimit;
		this.appendLimitSet = true;
	}

	public boolean isCreateDefaultMailboxes() {
		return createDefaultMailboxes;
	}

	public void setCreateDefaultMailboxes(boolean createDefaultMailboxes) {
		this.createDefaultMailboxes = createDefaultMailboxes;
		this.createDefaultMailboxesSet = true;
	}

	/** The line a client is given when the server refuses its connection: {@value}. */
	public static final String DEFAULT_SERVER_BUSY_MESSAGE = "* BYE Too busy or too many failed logins from your address, try again later";

	/**
	 * The line for a refused connection (too many connections, or an address banned for failed logins):
	 * the one set, else {@link #DEFAULT_SERVER_BUSY_MESSAGE}, a untagged BYE (RFC 9051 7.1.5).
	 */
	@Override
	public String getServerBusyMessage() {
		String ret = super.getServerBusyMessage();
		return ret == null ? DEFAULT_SERVER_BUSY_MESSAGE : ret;
	}

}
