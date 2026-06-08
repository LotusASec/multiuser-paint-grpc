import server.PaintServer;
import util.Config;
import util.Logger;

/**
 * Multi-User Paint gRPC Sunucu giriş noktası.
 * Kullanım: java Main [port]
 */
public class Main {
    public static void main(String[] args) throws Exception {
        int port = Config.PORT;
        if (args.length > 0) {
            try { port = Integer.parseInt(args[0]); }
            catch (NumberFormatException e) {
                System.err.println("Geçersiz port: " + args[0]);
                System.exit(1);
            }
        }
        Logger.info("Main", "Multi-User Paint gRPC Sunucu v2.0");
        Logger.info("Main", "Port: " + port);
        new PaintServer(port).start();
    }
}
