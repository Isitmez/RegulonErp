package com.regulon.central;

import com.regulon.Workspace;
import com.regulon.common.domain.*;
import com.regulon.security.domain.Session;
import com.sun.net.httpserver.*;
import java.io.IOException;
import java.lang.reflect.*;
import java.util.*;

final class WorkspaceHandler implements HttpHandler {
    private record Operation(Object service, Method method, boolean login) {}
    private final Map<String,Operation> routes = new HashMap<>();

    WorkspaceHandler(Workspace workspace) throws ReflectiveOperationException {
        for (Method service : Workspace.class.getDeclaredMethods()) {
            Object target = service.invoke(workspace);
            for (Method method : service.getReturnType().getDeclaredMethods()) {
                boolean login = service.getName().equals("auth") && method.getName().equals("authenticate");
                if (!login && method.getParameterTypes()[0] != Session.class)
                    throw new IllegalStateException("Missing session in " + method);
                if (routes.put(Protocol.route(service.getName(), method), new Operation(target, method, login)) != null)
                    throw new IllegalStateException("Ambiguous route: " + method);
            }
        }
    }

    @Override public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            Operation op = routes.get(exchange.getRequestURI().getRawPath());
            if (op == null || !"POST".equals(exchange.getRequestMethod())) {
                failure(exchange, 404, ErrorCode.NOT_FOUND, "Unknown operation");
                return;
            }
            try {
                var args = new Object[op.method.getParameterCount()];
                int first = op.login ? 0 : 1;
                if (!op.login) {
                    String header = exchange.getRequestHeaders().getFirst("Authorization");
                    if (header == null || !header.matches("Bearer [A-Za-z0-9_-]{43}"))
                        throw new RegulonException(ErrorCode.AUTHENTICATION, "Sign in required");
                    args[0] = new Session(header.substring(7));
                }
                byte[] body = exchange.getRequestBody().readNBytes(Protocol.MAX_REQUEST + 1);
                if (body.length > Protocol.MAX_REQUEST) {
                    failure(exchange, 413, ErrorCode.INVALID_INPUT, "Request too large");
                    return;
                }
                var params = Protocol.JSON.readTree(body);
                if (params == null || !params.isArray() || params.size() != args.length - first)
                    throw new IllegalArgumentException();
                var types = op.method.getGenericParameterTypes();
                for (int i = first; i < args.length; i++)
                    args[i] = Protocol.JSON.convertValue(params.get(i - first), Protocol.JSON.constructType(types[i]));
                Object result;
                try { result = op.method.invoke(op.service, args); }
                catch (InvocationTargetException e) {
                    if (e.getCause() instanceof RuntimeException r) throw r;
                    throw new IllegalStateException(e);
                } finally {
                    for (Object arg : args) if (arg instanceof char[] secret) Arrays.fill(secret, '\0');
                }
                send(exchange, 200, result);
            } catch (RegulonException e) {
                int status = switch(e.code()) {
                    case AUTHENTICATION -> 401; case AUTHORIZATION -> 403; case NOT_FOUND -> 404;
                    case DATABASE -> 500; default -> 400;
                };
                failure(exchange, status, e.code(), status == 500 ? "Database operation failed" : e.getMessage());
            } catch (IllegalArgumentException | com.fasterxml.jackson.core.JsonProcessingException e) {
                failure(exchange, 400, ErrorCode.INVALID_INPUT, "Invalid request");
            } catch (ReflectiveOperationException | RuntimeException e) {
                failure(exchange, 500, ErrorCode.DATABASE, "Operation failed");
            }
        }
    }
    private static void failure(HttpExchange ex, int status, ErrorCode code, String message) throws IOException {
        send(ex, status, new Protocol.Failure(code, message));
    }
    private static void send(HttpExchange ex, int status, Object value) throws IOException {
        byte[] bytes = Protocol.JSON.writeValueAsBytes(value);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }
}
