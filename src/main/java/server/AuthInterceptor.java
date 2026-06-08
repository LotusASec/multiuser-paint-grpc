package server;

import io.grpc.*;
import session.Session;
import session.SessionManager;

/**
 * gRPC sunucu interceptor'ı: her RPC çağrısının metadata'sından session-id alır,
 * SessionManager'dan doğrular ve geçerli Session nesnesini Context'e koyar.
 * Register ve Login metotları token gerektirmez (whitelist).
 */
public class AuthInterceptor implements ServerInterceptor {

    public static final Metadata.Key<String> SESSION_KEY =
        Metadata.Key.of("session-id", Metadata.ASCII_STRING_MARSHALLER);

    public static final Context.Key<Session> SESSION_CONTEXT_KEY =
        Context.key("session");

    private static final String SERVICE = "PaintService/";
    private final SessionManager sessionManager;

    public AuthInterceptor(SessionManager sessionManager) {
        this.sessionManager = sessionManager;
    }

    @Override
    public <Req, Resp> ServerCall.Listener<Req> interceptCall(
            ServerCall<Req, Resp> call,
            Metadata headers,
            ServerCallHandler<Req, Resp> next) {

        String method = call.getMethodDescriptor().getFullMethodName();

        // Kimlik doğrulaması gerekmeyen metotlar
        if (method.endsWith("/Register") || method.endsWith("/Login")) {
            return next.startCall(call, headers);
        }

        String sessionId = headers.get(SESSION_KEY);
        if (sessionId == null) {
            call.close(Status.UNAUTHENTICATED.withDescription("session-id eksik"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        Session session = sessionManager.getSession(sessionId);
        if (session == null) {
            call.close(Status.UNAUTHENTICATED.withDescription("Geçersiz oturum"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        session.updateLastPingTime();
        Context ctx = Context.current().withValue(SESSION_CONTEXT_KEY, session);
        return Contexts.interceptCall(ctx, call, headers, next);
    }
}
