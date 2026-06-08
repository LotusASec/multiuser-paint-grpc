package client.ui;

import javax.swing.*;
import java.awt.*;

/**
 * Login and registration panel with tabbed interface.
 */
public class LoginPanel extends JPanel {

    private final MainFrame mainFrame;
    private final JTextField loginUserField;
    private final JPasswordField loginPassField;
    private final JTextField regUserField;
    private final JPasswordField regPassField;
    private final JTextField regDisplayField;
    private final JLabel messageLabel;
    private final JTabbedPane tabs;

    public LoginPanel(MainFrame mainFrame) {
        this.mainFrame = mainFrame;
        setLayout(new GridBagLayout());

        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(new Color(180, 180, 180)),
            BorderFactory.createEmptyBorder(20, 30, 20, 30)
        ));
        card.setPreferredSize(new Dimension(400, 350));
        card.setMaximumSize(new Dimension(400, 350));

        // Title
        JLabel title = new JLabel("Multi-User Paint");
        title.setFont(new Font("SansSerif", Font.BOLD, 20));
        title.setAlignmentX(CENTER_ALIGNMENT);
        card.add(title);
        card.add(Box.createVerticalStrut(15));

        // Message label
        messageLabel = new JLabel(" ");
        messageLabel.setAlignmentX(CENTER_ALIGNMENT);
        messageLabel.setFont(new Font("SansSerif", Font.PLAIN, 12));
        card.add(messageLabel);
        card.add(Box.createVerticalStrut(10));

        // Tabs
        tabs = new JTabbedPane();

        // Login tab
        JPanel loginTab = new JPanel(new GridLayout(3, 2, 5, 8));
        loginTab.setBorder(BorderFactory.createEmptyBorder(15, 10, 10, 10));
        loginTab.add(new JLabel("Kullanıcı Adı:"));
        loginUserField = new JTextField(15);
        loginTab.add(loginUserField);
        loginTab.add(new JLabel("Şifre:"));
        loginPassField = new JPasswordField(15);
        loginTab.add(loginPassField);
        loginTab.add(new JLabel()); // spacer
        JButton loginBtn = new JButton("Giriş Yap");
        loginBtn.addActionListener(e -> doLogin());
        loginTab.add(loginBtn);

        // Register tab
        JPanel regTab = new JPanel(new GridLayout(4, 2, 5, 8));
        regTab.setBorder(BorderFactory.createEmptyBorder(15, 10, 10, 10));
        regTab.add(new JLabel("Kullanıcı Adı:"));
        regUserField = new JTextField(15);
        regTab.add(regUserField);
        regTab.add(new JLabel("Şifre:"));
        regPassField = new JPasswordField(15);
        regTab.add(regPassField);
        regTab.add(new JLabel("Görünen Ad:"));
        regDisplayField = new JTextField(15);
        regTab.add(regDisplayField);
        regTab.add(new JLabel()); // spacer
        JButton regBtn = new JButton("Kayıt Ol");
        regBtn.addActionListener(e -> doRegister());
        regTab.add(regBtn);

        tabs.addTab("Giriş", loginTab);
        tabs.addTab("Kayıt", regTab);
        card.add(tabs);

        add(card);

        // Enter key support
        loginPassField.addActionListener(e -> doLogin());
        regDisplayField.addActionListener(e -> doRegister());
    }

    private void doLogin() {
        String user = loginUserField.getText().trim();
        String pass = new String(loginPassField.getPassword());
        if (user.isEmpty() || pass.isEmpty()) {
            showMessage("Tüm alanları doldurun.", true);
            return;
        }
        mainFrame.sendLogin(user, pass);
    }

    private void doRegister() {
        String user = regUserField.getText().trim();
        String pass = new String(regPassField.getPassword());
        String display = regDisplayField.getText().trim();
        if (user.isEmpty() || pass.isEmpty() || display.isEmpty()) {
            showMessage("Tüm alanları doldurun.", true);
            return;
        }
        mainFrame.sendRegister(user, pass, display);
    }

    public void showMessage(String msg, boolean isError) {
        messageLabel.setText(msg);
        messageLabel.setForeground(isError ? Color.RED : new Color(0, 128, 0));
    }

    public void switchToLogin() {
        tabs.setSelectedIndex(0);
    }

    public String getUsername() {
        return loginUserField.getText().trim();
    }
}
