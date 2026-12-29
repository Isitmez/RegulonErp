package com.regulon.central;

import com.regulon.common.domain.ErrorCode;
import com.regulon.security.domain.*;
import com.regulon.support.BackendTest;
import com.sun.net.httpserver.*;
import org.junit.jupiter.api.Test;
import javax.net.ssl.*;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class SharedWorkspaceTest extends BackendTest {
    @Test void twoClientsShareDataAndPermissionsAreEnforcedOnEveryCall() throws Exception {
        var production = startedProduction(10);
        var data = production.order().data();
        var store = folder.resolve("test.p12");
        String tool = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        var keytool = Path.of(System.getProperty("java.home"), "bin", tool);
        assertEquals(0, new ProcessBuilder(keytool.toString(), "-genkeypair", "-noprompt", "-alias", "erp",
                "-keyalg", "RSA", "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1", "-validity", "1",
                "-keystore", store.toString(), "-storetype", "PKCS12", "-storepass", "test-credential").start().waitFor());
        var keys = KeyStore.getInstance(store.toFile(), "test-credential".toCharArray());
        var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, "test-credential".toCharArray());
        var tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(keys);
        var tls = SSLContext.getInstance("TLS");
        tls.init(km.getKeyManagers(), tm.getTrustManagers(), null);
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext(Protocol.PREFIX, new WorkspaceHandler(backend));
        server.start();
        try {
            var uri = URI.create("https://127.0.0.1:" + server.getAddress().getPort());
            var manager = RemoteWorkspace.connect(uri, HttpClient.newBuilder().sslContext(tls).build());
            var worker = RemoteWorkspace.connect(uri, HttpClient.newBuilder().sslContext(tls).build());
            var boss = manager.auth().authenticate("admin", PASSWORD);
            var account = manager.auth().createUser(boss, "warehouse", PASSWORD, Set.of(Role.INVENTORY_MANAGER));
            var session = worker.auth().authenticate("warehouse", PASSWORD);
            assertFalse(worker.auth().permissions(session).contains(Permission.MANAGE_USERS));
            assertEquals(data.product(), worker.products().get(session, data.product()).id());
            var productionId = production.production();
            assertEquals(productionId, worker.production().get(session, productionId).id());
            fails(ErrorCode.AUTHORIZATION, () -> worker.production().start(session, productionId));

            var image = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var png = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", png);
            manager.products().setPhoto(boss, data.product(), png.toByteArray());
            assertArrayEquals(png.toByteArray(), worker.products().photo(session, data.product()));
            fails(ErrorCode.AUTHORIZATION, () -> worker.products().setPhoto(session, data.product(), png.toByteArray()));
            var lot = worker.inventory().receipt(session, key(), data.fabric(), data.warehouse(), "LOT", "ROLL", 1000);
            assertEquals(lot, manager.inventory().getLot(boss, lot.id()));
            var count = worker.stockControl().startCount(session, data.warehouse(), "");
            assertTrue(count.lines().stream().anyMatch(line -> line.lotId() == lot.id()));
            fails(ErrorCode.AUTHORIZATION, () -> worker.products().update(session, data.product(), "P", "Changed"));
            fails(ErrorCode.AUTHORIZATION, () -> worker.auth().accounts(session));
            fails(ErrorCode.AUTHORIZATION, () -> worker.auth().securityLog(session, 10, 0));
            fails(ErrorCode.AUTHORIZATION, () -> worker.backups().createManaged(session, PASSWORD));
            manager.auth().setRoles(boss, account.id(), Set.of(Role.VIEWER));
            fails(ErrorCode.AUTHENTICATION, () -> worker.inventory().consume(session, key(), lot.id(), 1));
            var viewer = worker.auth().authenticate("warehouse", PASSWORD);
            assertEquals(lot, worker.inventory().getLot(viewer, lot.id()));
            fails(ErrorCode.AUTHORIZATION, () -> worker.inventory().consume(viewer, key(), lot.id(), 1));
            manager.auth().setActive(boss, account.id(), false);
            fails(ErrorCode.AUTHENTICATION, () -> worker.inventory().getLot(viewer, lot.id()));
        } finally { server.stop(0); }
    }
}
