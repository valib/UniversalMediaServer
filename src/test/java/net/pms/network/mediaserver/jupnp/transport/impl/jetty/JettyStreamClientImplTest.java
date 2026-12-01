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
package net.pms.network.mediaserver.jupnp.transport.impl.jetty;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.io.ClientConnector;
import org.eclipse.jetty.io.Transport;
import org.eclipse.jetty.util.Promise;
import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.jupnp.model.message.StreamRequestMessage;
import org.jupnp.model.message.StreamResponseMessage;
import org.jupnp.model.message.UpnpRequest;
import org.jupnp.transport.impl.jetty.StreamClientConfigurationImpl;

/**
 * Check that Jetty Http Client can handle special upnp methods
 */
public class JettyStreamClientImplTest {

	static HttpServer server;
	static String host;

	@BeforeAll
	public static void CreateServer() throws IOException {
		InetSocketAddress inetSocketAddress = new InetSocketAddress("127.0.0.1", 0);
		server = HttpServer.create(inetSocketAddress, 0);
		server.createContext("/", new RequestHttpHandler());
		server.start();
		host = server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort();
	}

	@AfterAll
	public static void StopServer() throws IOException {
		server.stop(0);
	}

	protected static class RequestHttpHandler implements HttpHandler {

		@Override
		public void handle(HttpExchange exchange) throws IOException {
			if (UpnpRequest.Method.SUBSCRIBE.getHttpName().equals(exchange.getRequestMethod())) {
				exchange.getResponseHeaders().add("method", UpnpRequest.Method.SUBSCRIBE.getHttpName());
				exchange.sendResponseHeaders(200, -1);
			} else if (UpnpRequest.Method.UNSUBSCRIBE.getHttpName().equals(exchange.getRequestMethod())) {
				exchange.getResponseHeaders().add("method", UpnpRequest.Method.UNSUBSCRIBE.getHttpName());
				exchange.sendResponseHeaders(200, -1);
			} else if (UpnpRequest.Method.NOTIFY.getHttpName().equals(exchange.getRequestMethod())) {
				exchange.getResponseHeaders().add("method", UpnpRequest.Method.NOTIFY.getHttpName());
				exchange.sendResponseHeaders(200, -1);
			} else {
				exchange.sendResponseHeaders(500, -1);
			}
		}

	}

	@Test
	public void testClientSubscribeMethod() {
		assertDoesNotThrow(() -> {
			testClientMethod(UpnpRequest.Method.SUBSCRIBE, null);
		});
	}

	@Test
	public void testClientUnsubscribeMethod() {
		assertDoesNotThrow(() -> {
			testClientMethod(UpnpRequest.Method.UNSUBSCRIBE, null);
		});
	}

	@Test
	public void testClientNotifyMethod() {
		assertDoesNotThrow(() -> {
			testClientMethod(UpnpRequest.Method.NOTIFY, "test");
		});
	}

	@Test
	@Timeout(10)
	public void requestTimesOutWhileTheServerWithholdsItsResponse() throws InterruptedException {
		CountDownLatch received = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		server.createContext("/pending", exchange -> {
			try {
				received.countDown();
				release.await(8, TimeUnit.SECONDS);
				exchange.sendResponseHeaders(200, -1);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} finally {
				exchange.close();
			}
		});
		ExecutorService executor = Executors.newFixedThreadPool(2);
		StreamClientConfigurationImpl configuration = new StreamClientConfigurationImpl(executor, 1);
		var client = JettyTransportConfiguration.INSTANCE.createStreamClient(executor, configuration);
		try {
			StreamRequestMessage message = new StreamRequestMessage(UpnpRequest.Method.GET, URI.create("http://" + host + "/pending"));
			long start = System.nanoTime();
			assertNull(client.sendRequest(message));
			long elapsed = System.nanoTime() - start;
			assertEquals(0, received.getCount(), "The server must receive the request before it times out");
			assertTrue(elapsed >= TimeUnit.SECONDS.toNanos(1) && elapsed < TimeUnit.SECONDS.toNanos(4),
				"Unexpected request duration: " + TimeUnit.NANOSECONDS.toMillis(elapsed) + " ms");
		} finally {
			release.countDown();
			client.stop();
			executor.shutdownNow();
			server.removeContext("/pending");
		}
	}

	@Test
	@Timeout(10)
	public void jettyUsesTheConfiguredConnectTimeoutAndPropagatesIt() {
		ExecutorService executor = Executors.newFixedThreadPool(2);
		StreamClientConfigurationImpl configuration = new StreamClientConfigurationImpl(executor, 3);
		JettyStreamClientImpl client = new JettyStreamClientImpl(configuration);
		try {
			assertEquals(3000, client.httpClient.getConnectTimeout());
			SocketTimeoutException timeout = new SocketTimeoutException("Connect Timeout");
			StreamRequestMessage message = new StreamRequestMessage(UpnpRequest.Method.GET, URI.create("http://" + host + "/"));
			Request request = client.createRequest(message).transport(new Transport.TCPIP() {
				@Override
				public void connect(SocketAddress address, Map<String, Object> context) {
					Promise<?> connection = (Promise<?>) context.get(ClientConnector.CONNECTION_PROMISE_CONTEXT_KEY);
					connection.failed(timeout);
				}
			});
			ExecutionException failure = assertThrows(ExecutionException.class, () -> client.createCallable(message, request).call());
			assertSame(timeout, failure.getCause());
		} finally {
			client.stop();
			executor.shutdownNow();
		}
	}

	@Test
	public void testClientServerError() {
		ExecutorService executorService = Executors.newFixedThreadPool(2);
		StreamClientConfigurationImpl configuration = new StreamClientConfigurationImpl(executorService, 1);
		JettyStreamClientImpl clients = new JettyStreamClientImpl(configuration);
		StreamRequestMessage requestMessage = new StreamRequestMessage(UpnpRequest.Method.GET, URI.create("http://" + host + "/"));
		Request request = clients.createRequest(requestMessage);
		try {
			StreamResponseMessage response = clients.createCallable(requestMessage, request).call();
			assertTrue(response.getOperation().getStatusCode() == 500);
		} catch (Exception ex) {
			fail(ex);
		}
	}

	private void testClientMethod(UpnpRequest.Method upnpMethod, String body) {
		ExecutorService executorService = Executors.newFixedThreadPool(2);
		StreamClientConfigurationImpl configuration = new StreamClientConfigurationImpl(executorService);
		JettyStreamClientImpl clients = new JettyStreamClientImpl(configuration);
		StreamRequestMessage requestMessage = new StreamRequestMessage(upnpMethod, URI.create("http://" + host + "/"));
		if (body != null) {
			requestMessage.setBody(body);
		}
		Request request = clients.createRequest(requestMessage);
		StreamResponseMessage response;
		try {
			response = clients.createCallable(requestMessage, request).call();
			String method = response.getHeaders().getFirstHeader("method");
			assertEquals(method, upnpMethod.getHttpName());
		} catch (Exception ex) {
			fail(ex);
		}
	}

}
