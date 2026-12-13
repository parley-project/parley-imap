package us.bringardner.parley.imap.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import us.bringardner.parley.imap.server.MessageStructure;

/** The cache of ENVELOPE and BODYSTRUCTURE text: kept, and bounded with the least recently used going first. */
public class TestMessageStructureCache {

	@Test
	void aKeptAnswerIsReturned() {
		String key = "TestMessageStructureCache|kept";
		assertNull(MessageStructure.cached(key));
		MessageStructure.cache(key, "(\"envelope\")");
		assertEquals("(\"envelope\")", MessageStructure.cached(key));
	}

	@Test
	void aFullCacheDropsTheLeastRecentlyUsedNotEverything() {
		String used = "TestMessageStructureCache|used";
		MessageStructure.cache(used, "kept in use");
		for (int i = 0; i < 5000; i++) {
			MessageStructure.cache("TestMessageStructureCache|fill|" + i, "v" + i);
			// a read counts as a use, so this one is never the least recently used
			assertNotNull(MessageStructure.cached(used), "dropped after " + i + " other answers");
		}
		assertNull(MessageStructure.cached("TestMessageStructureCache|fill|0"), "the oldest unused one went");
		assertEquals("v4999", MessageStructure.cached("TestMessageStructureCache|fill|4999"), "the newest is there");
	}
}
