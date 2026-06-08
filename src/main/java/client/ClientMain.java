package client;

import client.net.GrpcConnection;
import client.ui.MainFrame;

import javax.swing.*;
import java.awt.*;

/**
 * Multi-User Paint gRPC istemci giriş noktası.
 */
public class ClientMain {

    private static final String DEFAULT_HOST = "localhost";
    private static final int    DEFAULT_PORT = 9000;

    public static void main(String[] args) {
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); }
        catch (Exception ignored) {}

        SwingUtilities.invokeLater(ClientMain::showConnectDialog);
    }

    private static void showConnectDialog() {
        JTextField hostField  = new JTextField(DEFAULT_HOST, 15);
        JSpinner portSpinner  = new JSpinner(new SpinnerNumberModel(DEFAULT_PORT, 1, 65535, 1));
        portSpinner.setEditor(new JSpinner.NumberEditor(portSpinner, "#"));

        JPanel panel = new JPanel(new GridLayout(2, 2, 5, 5));
        panel.add(new JLabel("Sunucu:")); panel.add(hostField);
        panel.add(new JLabel("Port:"));  panel.add(portSpinner);

        int result = JOptionPane.showConfirmDialog(null, panel,
            "Sunucuya Bağlan", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) { System.exit(0); return; }

        String host = hostField.getText().trim();
        int port = (int) portSpinner.getValue();

        GrpcConnection connection = new GrpcConnection();
        try {
            connection.connect(host, port);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(null,
                "Bağlantı kurulamadı:\n" + e.getMessage(),
                "Bağlantı Hatası", JOptionPane.ERROR_MESSAGE);
            showConnectDialog();
            return;
        }

        MainFrame frame = new MainFrame(connection);
        frame.setVisible(true);

        frame.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                connection.disconnect();
            }
        });
    }
}
