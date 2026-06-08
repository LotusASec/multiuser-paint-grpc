package client.ui;

import javax.swing.*;
import java.awt.*;

/**
 * Sidebar panel showing active users in the current file.
 */
public class UserListPanel extends JPanel {

    private final DefaultListModel<String> listModel;
    private final JList<String> userList;

    public UserListPanel() {
        setLayout(new BorderLayout());
        setPreferredSize(new Dimension(150, 0));
        setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 1, 0, 0, Color.LIGHT_GRAY),
            BorderFactory.createEmptyBorder(5, 5, 5, 5)
        ));

        JLabel title = new JLabel("Aktif Kullanıcılar");
        title.setFont(new Font("SansSerif", Font.BOLD, 12));
        title.setBorder(BorderFactory.createEmptyBorder(0, 0, 5, 0));
        add(title, BorderLayout.NORTH);

        listModel = new DefaultListModel<>();
        userList = new JList<>(listModel);
        userList.setFont(new Font("SansSerif", Font.PLAIN, 12));
        userList.setCellRenderer(new UserCellRenderer());
        add(new JScrollPane(userList), BorderLayout.CENTER);
    }

    public void addUser(String username) {
        if (!listModel.contains(username)) {
            listModel.addElement(username);
        }
    }

    public void removeUser(String username) {
        listModel.removeElement(username);
    }

    public void clear() {
        listModel.clear();
    }

    /**
     * Custom cell renderer with colored dot indicator.
     */
    private static class UserCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value,
                int index, boolean selected, boolean focus) {
            super.getListCellRendererComponent(list, value, index, selected, focus);
            setText("● " + value);
            setForeground(new Color(0, 128, 0));
            return this;
        }
    }
}
