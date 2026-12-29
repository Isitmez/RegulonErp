package com.regulon.central;

import com.regulon.Backend;
import com.regulon.common.infrastructure.database.DatabaseConfig;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.concurrent.*;

public final class CentralServer {
    public static void main(String[] args) throws Exception {
        if (System.getenv("REGULON_DB_PASSWORD") == null || System.getenv("REGULON_DB_PASSWORD").isBlank()
                || DatabaseConfig.DEFAULT_PASSWORD.equals(System.getenv("REGULON_DB_PASSWORD")))
            throw new IllegalStateException("Configure a dedicated REGULON_DB_PASSWORD on the server");
        var backend = Backend.initialize(DatabaseConfig.forSchema(System.getenv().getOrDefault("REGULON_DATABASE", "regulon")));
        if (args.length == 2 && args[0].equals("bootstrap")) {
            var console = System.console();
            if (console == null) throw new IllegalStateException("Run bootstrap from an interactive server console");
            char[] password = console.readPassword("Initial administrator password: ");
            try { backend.auth().bootstrapAdmin(args[1], password); }
            finally { Arrays.fill(password, '\0'); }
            return;
        }
        if (args.length != 0) throw new IllegalArgumentException("Expected no arguments, or bootstrap USERNAME");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8181), 64);
        var workers = Executors.newFixedThreadPool(16);
        server.setExecutor(workers);
        server.createContext(Protocol.PREFIX, new WorkspaceHandler(backend));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { server.stop(1); workers.shutdown(); }));
        server.start();
        System.out.println("ERP service listening on loopback port 8181");
    }
}
