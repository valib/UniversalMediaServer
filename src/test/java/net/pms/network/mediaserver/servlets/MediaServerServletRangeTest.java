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
package net.pms.network.mediaserver.servlets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import net.pms.PMS;
import net.pms.configuration.UmsConfiguration;
import net.pms.renderers.Renderer;
import net.pms.store.StoreResource;
import net.pms.store.item.RealFile;
import net.pms.util.ByteRange;
import net.pms.util.Range;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;
import org.eclipse.jetty.http.HttpTester;
import org.eclipse.jetty.server.LocalConnector;
import org.eclipse.jetty.server.Server;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MediaServerServletRangeTest {
	private static final byte[] VIDEO = new byte[] {0x47, 1, 2, 3, 4, 5};
	private static Server server;
	private static LocalConnector connector;

	@BeforeAll
	static void startServer() throws Exception {
		PMS.setConfiguration(new UmsConfiguration(false));
		Renderer renderer = new Renderer((String) null);
		RealFile transcode = video(renderer, StoreResource.TRANS_SIZE);
		RealFile file = video(renderer, VIDEO.length);
		server = new Server();
		connector = new LocalConnector(server);
		server.addConnector(connector);
		ServletContextHandler context = new ServletContextHandler();
		ServletHolder servlet = new ServletHolder(new HttpServlet() {
			@Override
			protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
				RealFile item = req.getRequestURI().equals("/file") ? file : transcode;
				MediaServerServlet.sendMediaResponse(req, resp, renderer, item, "video.ts");
			}
		});
		servlet.setAsyncSupported(true);
		context.addServlet(servlet, "/*");
		server.setHandler(context);
		server.start();
	}

	private static RealFile video(Renderer renderer, long length) {
		return new RealFile(renderer, new File("video.ts")) {
			@Override
			public long length() {
				return length;
			}

			@Override
			public String getMimeType() {
				return "video/MP2T";
			}

			@Override
			public InputStream getInputStream(Range range) {
				int offset = range instanceof ByteRange bytes ? Math.toIntExact(bytes.getStart()) : 0;
				return new ByteArrayInputStream(VIDEO, offset, VIDEO.length - offset);
			}
		};
	}

	@AfterAll
	static void stopServer() throws Exception {
		if (server != null) {
			server.stop();
		}
	}

	private static HttpTester.Response get(String path, String range) throws Exception {
		String request = "GET " + path + " HTTP/1.1\r\nHost: localhost\r\nRange: bytes=" + range + "\r\nConnection: close\r\n\r\n";
		return HttpTester.parseResponse(connector.getResponse(StandardCharsets.US_ASCII.encode(request), 10, TimeUnit.SECONDS));
	}

	@Test
	void wholeTranscodeHasNoInventedRangeOrLength() throws Exception {
		HttpTester.Response response = get("/transcode", "0-");
		assertEquals(200, response.getStatus());
		assertNull(response.get("Content-Range"));
		assertArrayEquals(VIDEO, response.getContentBytes());
	}

	@Test
	void boundedProbeReturnsExactlyTheRequestedBytes() throws Exception {
		HttpTester.Response response = get("/transcode", "1-3");
		assertEquals(206, response.getStatus());
		assertEquals("bytes 1-3/*", response.get("Content-Range"));
		assertEquals("3", response.get("Content-Length"));
		assertArrayEquals(Arrays.copyOfRange(VIDEO, 1, 4), response.getContentBytes());
	}

	@Test
	void oneByteProbeIsDistinctFromAFullResponse() throws Exception {
		HttpTester.Response response = get("/transcode", "0-0");
		assertEquals(206, response.getStatus());
		assertEquals("bytes 0-0/*", response.get("Content-Range"));
		assertArrayEquals(new byte[] {VIDEO[0]}, response.getContentBytes());
	}

	@Test
	void knownLengthFileKeepsItsRangeAndLength() throws Exception {
		HttpTester.Response response = get("/file", "0-");
		assertEquals(206, response.getStatus());
		assertEquals("bytes 0-5/6", response.get("Content-Range"));
		assertEquals("6", response.get("Content-Length"));
		assertArrayEquals(VIDEO, response.getContentBytes());
	}
}
