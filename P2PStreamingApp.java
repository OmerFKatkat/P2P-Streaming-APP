import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent;

public class P2PStreamingApp extends JFrame implements NetworkManager.NetworkListener {
    private static final Color STATUS_CONNECTED = new Color(46, 125, 50);
    private static final Color STATUS_DISCONNECTED = new Color(198, 40, 40);
    private final NetworkManager networkManager;
    private JMenuItem connectMenuItem;
    private JMenuItem disconnectMenuItem;
    private JMenuItem setRootFolderMenuItem;
    private JMenuItem setBufferFolderMenuItem;
    private JLabel statusLabel;
    private JLabel rootFolderLabel;
    private JLabel bufferFolderLabel;
    private JTextField searchField;
    private JButton searchButton;
    private DefaultListModel<VideoInfo> videoListModel;
    private JList<VideoInfo> videoList;
    private StreamTableModel streamTableModel;
    private JTable streamTable;
    private EmbeddedMediaPlayerComponent mediaPlayerComponent;
    private JProgressBar bufferProgressBar;
    private JTextArea eventLogArea;

    public P2PStreamingApp() {
        super("P2P Video Streaming Application");

        networkManager = NetworkManager.getInstance();
        networkManager.addListener(this);
        initializeUI();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                mediaPlayerComponent.release();
            }
        });
        setupMenuBar();
        updateUIState();
        networkManager.setRootVideoFolder(new File("den"));
        networkManager.setBufferFolder(new File("denbuffer"));
        updateFolderLabels();
    }

    private void initializeUI() {
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1000, 750);
        setMinimumSize(new Dimension(800, 600));
        setLocationRelativeTo(null);

        JPanel mainPanel = new JPanel(new BorderLayout(5, 5));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        mainPanel.add(createStatusBar(), BorderLayout.NORTH);
        JSplitPane centerSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        centerSplit.setResizeWeight(0.35);
        centerSplit.setDividerLocation(350);
        centerSplit.setLeftComponent(createLeftPanel());
        centerSplit.setRightComponent(createRightPanel());
        mainPanel.add(centerSplit, BorderLayout.CENTER);
        mainPanel.add(createBottomPanel(), BorderLayout.SOUTH);
        setContentPane(mainPanel);
    }

    private void setupMenuBar() {
        JMenuBar menuBar = new JMenuBar();
        JMenu streamMenu = new JMenu("Stream");
        connectMenuItem = new JMenuItem("Connect");
        connectMenuItem.addActionListener(e -> onConnect());
        disconnectMenuItem = new JMenuItem("Disconnect");
        disconnectMenuItem.addActionListener(e -> onDisconnect());
        disconnectMenuItem.setEnabled(false);
        streamMenu.add(connectMenuItem);
        streamMenu.add(disconnectMenuItem);
        streamMenu.addSeparator();
        setRootFolderMenuItem = new JMenuItem("Set Root Video Folder");
        setRootFolderMenuItem.addActionListener(e -> onSetRootFolder());
        setBufferFolderMenuItem = new JMenuItem("Set Buffer Folder");
        setBufferFolderMenuItem.addActionListener(e -> onSetBufferFolder());
        streamMenu.add(setRootFolderMenuItem);
        streamMenu.add(setBufferFolderMenuItem);
        streamMenu.addSeparator();
        menuBar.add(streamMenu);
        JMenu helpMenu = new JMenu("Help");
        JMenuItem aboutMenuItem = new JMenuItem("About");
        aboutMenuItem.addActionListener(e -> onAbout());
        helpMenu.add(aboutMenuItem);
        menuBar.add(helpMenu);
        setJMenuBar(menuBar);
    }

    private JPanel createStatusBar() {
        JPanel statusBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 20, 5));
        statusBar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Color.LIGHT_GRAY));

        statusLabel = new JLabel("Status: DISCONNECTED");
        statusLabel.setFont(new Font("SansSerif", Font.BOLD, 12));
        statusLabel.setForeground(STATUS_DISCONNECTED);

        rootFolderLabel = new JLabel("Root Video Folder: Not Set");
        rootFolderLabel.setFont(new Font("SansSerif", Font.PLAIN, 11));

        bufferFolderLabel = new JLabel("Buffer Folder: Not Set");
        bufferFolderLabel.setFont(new Font("SansSerif", Font.PLAIN, 11));

        statusBar.add(statusLabel);
        statusBar.add(Box.createHorizontalStrut(30));
        statusBar.add(rootFolderLabel);
        statusBar.add(Box.createHorizontalStrut(20));
        statusBar.add(bufferFolderLabel);

        return statusBar;
    }

    private JPanel createLeftPanel() {
        JPanel leftPanel = new JPanel(new BorderLayout(5, 10));
        leftPanel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        JPanel searchPanel = new JPanel(new BorderLayout(5, 5));
        searchPanel.setBorder(BorderFactory.createTitledBorder("Search Videos"));
        JPanel searchInputPanel = new JPanel(new BorderLayout(5, 0));
        searchInputPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        searchField = new JTextField();
        searchField.setFont(new Font("SansSerif", Font.PLAIN, 13));
        searchField.addActionListener(e -> onSearch());
        searchButton = new JButton("Search");
        searchButton.addActionListener(e -> onSearch());
        searchInputPanel.add(searchField, BorderLayout.CENTER);
        searchInputPanel.add(searchButton, BorderLayout.EAST);
        searchPanel.add(searchInputPanel, BorderLayout.CENTER);
        leftPanel.add(searchPanel, BorderLayout.NORTH);
        JPanel videoListPanel = new JPanel(new BorderLayout());
        videoListPanel.setBorder(BorderFactory.createTitledBorder("Available Videos in Network"));
        videoListModel = new DefaultListModel<>();
        videoList = new JList<>(videoListModel);
        videoList.setFont(new Font("SansSerif", Font.PLAIN, 12));
        videoList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        videoList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    onVideoDoubleClick();
                }
            }
        });
        JScrollPane videoScrollPane = new JScrollPane(videoList);
        videoScrollPane.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        videoListPanel.add(videoScrollPane, BorderLayout.CENTER);
        leftPanel.add(videoListPanel, BorderLayout.CENTER);
        return leftPanel;
    }

    private JPanel createRightPanel() {
        JPanel rightPanel = new JPanel(new BorderLayout(5, 5));
        rightPanel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        JPanel streamsPanel = new JPanel(new BorderLayout());
        streamsPanel.setBorder(BorderFactory.createTitledBorder("Active Streams"));
        streamsPanel.setPreferredSize(new Dimension(0, 120));
        streamTableModel = new StreamTableModel();
        streamTable = new JTable(streamTableModel);
        streamTable.setFont(new Font("SansSerif", Font.PLAIN, 11));
        streamTable.setRowHeight(22);
        streamTable.getTableHeader().setFont(new Font("SansSerif", Font.BOLD, 11));
        streamTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    int row = streamTable.getSelectedRow();
                    if (row != -1) {
                        StreamInfo stream = streamTableModel.getStream(row);
                        File buffer = networkManager.getBufferFolder();
                        playVideo(new File(buffer, stream.getVideoName()).getAbsolutePath());
                    }
                }
            }
        });
        JScrollPane tableScrollPane = new JScrollPane(streamTable);
        tableScrollPane.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        streamsPanel.add(tableScrollPane, BorderLayout.CENTER);
        rightPanel.add(streamsPanel, BorderLayout.NORTH);
        JPanel playerContainer = new JPanel(new BorderLayout());
        playerContainer.setBorder(BorderFactory.createTitledBorder("Video Player"));
        mediaPlayerComponent = new EmbeddedMediaPlayerComponent();
        playerContainer.add(mediaPlayerComponent, BorderLayout.CENTER);
        rightPanel.add(playerContainer, BorderLayout.CENTER);
        return rightPanel;
    }

    private JPanel createBottomPanel() {
        JPanel bottomPanel = new JPanel(new BorderLayout(5, 5));
        JPanel bufferPanel = new JPanel(new BorderLayout(10, 0));
        bufferPanel.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
        JLabel bufferLabel = new JLabel("Global Buffer Status:");
        bufferLabel.setFont(new Font("SansSerif", Font.BOLD, 12));
        bufferProgressBar = new JProgressBar(0, 100);
        bufferProgressBar.setValue(0);
        bufferProgressBar.setStringPainted(true);
        bufferProgressBar.setPreferredSize(new Dimension(0, 20));
        bufferPanel.add(bufferLabel, BorderLayout.WEST);
        bufferPanel.add(bufferProgressBar, BorderLayout.CENTER);
        bottomPanel.add(bufferPanel, BorderLayout.NORTH);
        JPanel eventLogPanel = new JPanel(new BorderLayout());
        eventLogPanel.setBorder(BorderFactory.createTitledBorder("Event Log"));
        eventLogPanel.setPreferredSize(new Dimension(0, 120));
        eventLogArea = new JTextArea();
        eventLogArea.setEditable(false);
        eventLogArea.setFont(new Font("Monospaced", Font.PLAIN, 11));
        eventLogArea.setLineWrap(true);
        eventLogArea.setWrapStyleWord(true);
        JScrollPane logScrollPane = new JScrollPane(eventLogArea);
        logScrollPane.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        eventLogPanel.add(logScrollPane, BorderLayout.CENTER);
        bottomPanel.add(eventLogPanel, BorderLayout.CENTER);
        return bottomPanel;
    }

    private void onConnect() {
        networkManager.connect();
    }

    private void onDisconnect() {
        networkManager.disconnect();
    }

    private void onSetRootFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Select Root Video Folder");

        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File folder = chooser.getSelectedFile();
            networkManager.setRootVideoFolder(folder);
            updateFolderLabels();
        }
    }

    private void onSetBufferFolder() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Select Buffer Folder");

        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File folder = chooser.getSelectedFile();
            networkManager.setBufferFolder(folder);
            updateFolderLabels();
        }
    }

    private void onAbout() {
        JOptionPane.showMessageDialog(this,
                "P2P Video Streaming Application\n\n" +
                        "CSE471 - Data Communications and Computer Networks\n",
                "About",
                JOptionPane.INFORMATION_MESSAGE);
    }

    private void onSearch() {
        String query = searchField.getText().trim();
        if (query.isEmpty()) {
            updateVideoList(networkManager.getAvailableVideos());
        } else {
            List<VideoInfo> results = networkManager.searchVideos(query);
            updateVideoList(results);
        }
    }

    private void onVideoDoubleClick() {
        VideoInfo selected = videoList.getSelectedValue();
        if (selected != null) {
            if ("localhost".equals(selected.getSourcePeer())) {
                File root = networkManager.getRootVideoFolder();
                if (root != null) {
                    String filePath = new File(root, selected.getFileName()).getAbsolutePath();
                    playVideo(filePath);
                }
            } else if (networkManager.isConnected()) {
                StreamInfo stream = networkManager.startStream(selected);
                streamTableModel.addStream(stream);
            }
        }
    }

    private void playVideo(String videoPath) {
        File videoFile = new File(videoPath);
        if (videoFile.exists()) {
            mediaPlayerComponent.mediaPlayer().controls().stop();
            mediaPlayerComponent.mediaPlayer().media().start(videoFile.getAbsolutePath());
        }
    }

    private void updateUIState() {
        boolean connected = networkManager.isConnected();
        connectMenuItem.setEnabled(!connected);
        disconnectMenuItem.setEnabled(connected);
        searchButton.setEnabled(connected);
        if (connected) {
            statusLabel.setText("Status: CONNECTED");
            statusLabel.setForeground(STATUS_CONNECTED);
        } else {
            statusLabel.setText("Status: DISCONNECTED");
            statusLabel.setForeground(STATUS_DISCONNECTED);
        }
    }

    private void updateFolderLabels() {
        File rootFolder = networkManager.getRootVideoFolder();
        File bufferFolder = networkManager.getBufferFolder();
        String path = rootFolder.getAbsolutePath();
        if (path.length() > 35) {
            path = path.substring(0, 15) + "..." + path.substring(path.length() - 17);
        }
        rootFolderLabel.setText("Root Video Folder: " + path);
        path = bufferFolder.getAbsolutePath();
        if (path.length() > 35) {
            path = path.substring(0, 15) + "..." + path.substring(path.length() - 17);
        }
        bufferFolderLabel.setText("Buffer Folder: " + path);
    }

    private void updateVideoList(List<VideoInfo> videos) {
        videoListModel.clear();
        for (VideoInfo video : videos) {
            videoListModel.addElement(video);
        }
    }

    private void appendLog(String message) {
        SwingUtilities.invokeLater(() -> {
            eventLogArea.append(message + "\n");
            eventLogArea.setCaretPosition(eventLogArea.getDocument().getLength());
        });
    }

    @Override
    public void onConnectionStateChanged(boolean connected) {
        SwingUtilities.invokeLater(this::updateUIState);
    }

    @Override
    public void onPeerDiscovered(String peerAddress) {
    }

    @Override
    public void onVideoFound(VideoInfo video) {
        SwingUtilities.invokeLater(() -> {
            if (!videoListModel.contains(video)) {
                videoListModel.addElement(video);
            }
        });
    }

    @Override
    public void onStreamUpdated(StreamInfo stream) {
        SwingUtilities.invokeLater(() -> {
            streamTableModel.fireTableDataChanged();
            bufferProgressBar.setValue(networkManager.getGlobalBufferPercent());

            if (!stream.isPlaybackStarted() && stream.getProgressPercent() >= 10) {
                File buffer = networkManager.getBufferFolder();
                if (buffer == null)
                    buffer = new File(".");
                File videoFile = new File(buffer, stream.getVideoName());
                if (videoFile.exists() && videoFile.length() > 0) {
                    stream.setPlaybackStarted(true);
                    playVideo(videoFile.getAbsolutePath());
                    appendLog("Started progressive playback: " + stream.getVideoName() + " (buffered "
                            + stream.getProgressPercent() + "%)");
                }
            }
        });
    }

    @Override
    public void onLogMessage(String message) {
        appendLog(message);
    }

    private class StreamTableModel extends AbstractTableModel {
        private final String[] columnNames = { "Video", "Source Peer", "Progress %", "Status" };
        private final List<StreamInfo> streams = new ArrayList<>();

        public void addStream(StreamInfo stream) {
            streams.add(stream);
            fireTableDataChanged();
        }

        public StreamInfo getStream(int rowIndex) {
            return streams.get(rowIndex);
        }

        @Override
        public int getRowCount() {
            return streams.size();
        }

        @Override
        public int getColumnCount() {
            return columnNames.length;
        }

        @Override
        public String getColumnName(int column) {
            return columnNames[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            StreamInfo stream = streams.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> stream.getVideoName();
                case 1 -> stream.getSourcePeer();
                case 2 -> stream.getProgressPercent() + "%";
                case 3 -> stream.getStatus().toString();
                default -> "";
            };
        }
    }

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception e) {
        }

        SwingUtilities.invokeLater(() -> {
            P2PStreamingApp app = new P2PStreamingApp();
            app.setVisible(true);
        });
    }
}
