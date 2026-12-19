package com.regulon.central;

import com.regulon.Workspace;
import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.security.domain.Session;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.lang.reflect.InvocationHandler;

public final class RemoteWorkspace {
    private final URI origin;
    private final HttpClient client;
    private RemoteWorkspace(URI origin, HttpClient client) {
        this.client = client;
        if (!"https".equalsIgnoreCase(origin.getScheme()) || origin.getHost() == null ||
                origin.getUserInfo() != null || origin.getRawQuery() != null || origin.getFragment() != null ||
                !(origin.getPath().isEmpty() || origin.getPath().equals("/")))
            throw new IllegalArgumentException("Enter the HTTPS origin of the ERP server");
        this.origin = origin;
    }

    public static Workspace connect(URI origin) {
        return connect(origin, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    static Workspace connect(URI origin, HttpClient client) {
        var remote = new RemoteWorkspace(origin, client);
        var services = new HashMap<Method, Object>();
        for (var service : Workspace.class.getDeclaredMethods()) {
            var api = service.getReturnType();
            services.put(service, proxy(api, (p, method, args) -> remote.call(service.getName(), method, args)));
        }
        return Workspace.class.cast(proxy(Workspace.class, (p, service, ignored) -> services.get(service)));
    }

    private static Object proxy(Class<?> api, InvocationHandler invoke) {
        return Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api}, (self, method, args) -> {
            if (method.getDeclaringClass() != Object.class) return invoke.invoke(self, method, args);
            return switch (method.getName()) {
                case "toString" -> "Remote " + api.getSimpleName();
                case "hashCode" -> System.identityHashCode(self);
                case "equals" -> self == args[0];
                default -> throw new IllegalStateException(method.getName());
            };
        });
    }

    private Object call(String service, Method method, Object[] args) {
        boolean authenticated = args[0] instanceof Session;
        var request = HttpRequest.newBuilder(origin.resolve(Protocol.route(service, method)))
                .timeout(Duration.ofMinutes(3)).header("Content-Type", "application/json");
        if (authenticated) request.header("Authorization", "Bearer " + ((Session)args[0]).token());
        try {
            byte[] payload = Protocol.JSON.writeValueAsBytes(Arrays.copyOfRange(args, authenticated ? 1 : 0, args.length));
            var response = client.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                var failure = Protocol.JSON.readValue(response.body(), Protocol.Failure.class);
                throw new RegulonException(failure.code(), failure.message());
            }
            if (method.getReturnType() == void.class) return null;
            return Protocol.JSON.readValue(response.body(), Protocol.JSON.constructType(method.getGenericReturnType()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ERP request interrupted", e);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot communicate with the ERP server", e);
        }
    }
}
