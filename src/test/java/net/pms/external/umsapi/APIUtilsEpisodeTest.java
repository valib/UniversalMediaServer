/*
 * This file is part of Universal Media Server, based on PS3 Media Server.
 *
 * This program is a free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; version 2 of the License only.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 *
 * You should have received a copy of the GNU General Public License along with
 * this program; if not, write to the Free Software Foundation, Inc., 51
 * Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package net.pms.external.umsapi;

import net.pms.PMS;
import net.pms.TestHelper;
import net.pms.configuration.UmsConfiguration;
import net.pms.util.FileNameMetadata;
import net.pms.util.FileUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class APIUtilsEpisodeTest {

	@BeforeAll
	static void setUp() throws Exception {
		TestHelper.setLoggingWarn();
		PMS.setConfiguration(new UmsConfiguration(false));
	}

	@Test
	void matchesCombinedPilotReturnedForFirstEpisodeFilename() {
		FileNameMetadata filename = FileUtil.getFileNameMetadata("Stargate+Atlantis+-+S01E01.mp4", null);
		assertEquals(1, filename.getTvSeasonNumber());
		assertEquals("01", filename.getTvEpisodeNumber());
		assertTrue(APIUtils.episodeNumbersMatch(filename.getTvEpisodeNumber(), "1-02"));
	}

	@Test
	void comparesEpisodeNumbersWithoutLeadingZeroes() {
		assertTrue(APIUtils.episodeNumbersMatch("01", "1"));
		assertTrue(APIUtils.episodeNumbersMatch("1", "01"));
		assertTrue(APIUtils.episodeNumbersMatch("010", "10"));
		assertTrue(APIUtils.episodeNumbersMatch("00", "0"));
	}

	@Test
	void matchesCombinedFileToMetadataForItsFirstEpisode() {
		assertTrue(APIUtils.episodeNumbersMatch("01-02", "1"));
		assertTrue(APIUtils.episodeNumbersMatch("1-02", "01"));
		assertFalse(APIUtils.episodeNumbersMatch("02", "1-02"));
		assertFalse(APIUtils.episodeNumbersMatch("01-02", "2"));
	}

	@Test
	void requiresExplicitEpisodeRangesToAgree() {
		assertTrue(APIUtils.episodeNumbersMatch("01-02", "1-02"));
		assertTrue(APIUtils.episodeNumbersMatch("01-02-03", "1-2-3"));
		assertFalse(APIUtils.episodeNumbersMatch("01-03", "1-02"));
		assertFalse(APIUtils.episodeNumbersMatch("01-02", "1-03"));
	}

	@Test
	void rejectsNumericPrefixCollisions() {
		assertFalse(APIUtils.episodeNumbersMatch("01", "10"));
		assertFalse(APIUtils.episodeNumbersMatch("10", "1"));
		assertFalse(APIUtils.episodeNumbersMatch("010", "01"));
		assertFalse(APIUtils.episodeNumbersMatch("100-101", "10"));
	}

	@Test
	void rejectsMissingAndMalformedEpisodeNumbers() {
		for (String invalid : new String[] {null, "", " ", "-1", "1-", "1--2", "1-01", "2-1", "1-title", "2147483648"}) {
			assertFalse(APIUtils.episodeNumbersMatch("01", invalid), "API episode: " + invalid);
			assertFalse(APIUtils.episodeNumbersMatch(invalid, "01"), "Filename episode: " + invalid);
		}
	}

	@Test
	void preservesExactDateMatchingForDailyShows() {
		assertTrue(APIUtils.episodeNumbersMatch("03/18", "03/18"));
		assertFalse(APIUtils.episodeNumbersMatch("03/18", "03/19"));
		assertFalse(APIUtils.episodeNumbersMatch("03/18", "03"));
	}
}
