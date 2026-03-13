import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

public class NetworkManager {

    private static NetworkManager instance;
    private static final int DISCOVERY_PORT = 50000;
    private static final int DEFAULT_TTL = 5;

    private boolean connected = false;
    private File rootVideoFolder;
    private File bufferFolder;
    private String peerId;
    private final List<String> discoveredPeers = new CopyOnWriteArrayList<>();
    private final List<VideoInfo> availableVideos = new CopyOnWriteArrayList<>();
    private final List<StreamInfo> activeStreams = new CopyOnWriteArrayList<>();
    private DatagramSocket discoverySocket;
    private Thread discoveryThread;
    private Thread responseListenerThread;
    private Thread discoveryBroadcasterThread;
    private volatile boolean listening = false;
    private ExecutorService executorService;
    private final List<NetworkListener> listeners = new CopyOnWriteArrayList<>();

    public interface NetworkListener {
        void onConnectionStateChanged(boolean connected);

        void onPeerDiscovered(String peerAddress);

        void onVideoFound(VideoInfo video);

        void onStreamUpdated(StreamInfo stream);

        void onLogMessage(String message);
    }

    private NetworkManager() {
        this.peerId = "gui-client-" + System.currentTimeMillis();
        this.executorService = Executors.newCachedThreadPool();
    }

    public static synchronized NetworkManager getInstance() {
        if (instance == null) {
            instance = new NetworkManager();
        }
        return instance;
    }

    public void addListener(NetworkListener listener) {
        listeners.add(listener);
    }

    public void connect() {
        if (connected)
            return;
        listening = true;
        try {
            discoverySocket = new DatagramSocket(DISCOVERY_PORT + 1);
            discoverySocket.setBroadcast(true);
            discoverySocket.setSoTimeout(1000);
            discoveryThread = new Thread(this::listenForDiscovery, "DiscoveryListener");
            discoveryThread.setDaemon(true);
            discoveryThread.start();
        } catch (Exception e) {
            notifyLog("Note: Local discovery disabled");
        }
        responseListenerThread = new Thread(this::listenForResponses, "ResponseListener");
        responseListenerThread.setDaemon(true);
        responseListenerThread.start();
        discoveryBroadcasterThread = new Thread(this::runDiscoveryBroadcaster, "DiscoveryBroadcaster");
        discoveryBroadcasterThread.setDaemon(true);
        discoveryBroadcasterThread.start();
        sendDiscoveryBroadcast();
        connectToDockerPeers();
        connected = true;
        notifyConnectionStateChanged(true);
        notifyLog("Connected to overlay network.");
    }

    private static final String[] DOCKER_PEERS = {
            "localhost:5011",
            "localhost:5012",
            "localhost:5013"
    };

    private static final java.util.Map<String, String> PEER_DISPLAY_MAP = new java.util.HashMap<>() {
        {
            put("localhost:5011", "172.20.0.10:5001");
            put("localhost:5012", "172.20.0.11:5001");
            put("localhost:5013", "172.20.0.12:5001");
        }
    };

    private static final java.util.Map<String, String> PEER_CONNECTION_MAP = new java.util.HashMap<>() {
        {
            put("172.20.0.10:5001", "localhost:5011");
            put("172.20.0.11:5001", "localhost:5012");
            put("172.20.0.12:5001", "localhost:5013");
        }
    };

    private void connectToDockerPeers() {
        notifyLog("Connecting to Docker peers...");
        for (String peerAddress : DOCKER_PEERS) {
            executorService.submit(() -> {
                String[] parts = peerAddress.split(":");
                String host = parts[0];
                int port = Integer.parseInt(parts[1]);
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(host, port), 2000);
                    String displayAddress = PEER_DISPLAY_MAP.getOrDefault(peerAddress, peerAddress);
                    if (!discoveredPeers.contains(peerAddress)) {
                        discoveredPeers.add(peerAddress);
                        notifyPeerDiscovered(displayAddress);
                        notifyLog("Connected to Docker peer: " + displayAddress);
                    }
                } catch (Exception e) {
                    String displayAddress = PEER_DISPLAY_MAP.getOrDefault(peerAddress, peerAddress);
                    notifyLog("Docker peer not available: " + displayAddress);
                }
            });
        }
    }

    public void disconnect() {
        if (!connected)
            return;
        listening = false;
        if (discoverySocket != null && !discoverySocket.isClosed()) {
            discoverySocket.close();
        }
        if (discoveryThread != null)
            discoveryThread.interrupt();
        if (responseListenerThread != null)
            responseListenerThread.interrupt();
        if (discoveryBroadcasterThread != null)
            discoveryBroadcasterThread.interrupt();
        discoveredPeers.clear();
        availableVideos.clear();
        connected = false;
        notifyConnectionStateChanged(false);
        notifyLog("Disconnected from overlay network.");
    }

    public boolean isConnected() {
        return connected;
    }

    public void setRootVideoFolder(File folder) {
        this.rootVideoFolder = folder;
        notifyLog("Root video folder set: " + folder.getAbsolutePath());
        if (folder.isDirectory()) {
            scanVideosInFolder(folder);
        }
    }

    public File getRootVideoFolder() {
        return rootVideoFolder;
    }

    public void setBufferFolder(File folder) {
        this.bufferFolder = folder;
        notifyLog("Buffer folder set: " + folder.getAbsolutePath());
    }

    public File getBufferFolder() {
        return bufferFolder;
    }

    public List<VideoInfo> searchVideos(String query) {
        List<VideoInfo> results = new ArrayList<>();
        String lowerQuery = query.toLowerCase();
        for (VideoInfo video : availableVideos) {
            if (video.getFileName().toLowerCase().contains(lowerQuery)) {
                results.add(video);
            }
        }
        searchDockerPeers(query);
        try {
            Thread.sleep(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (VideoInfo video : availableVideos) {
            if (video.getFileName().toLowerCase().contains(lowerQuery) && !results.contains(video)) {
                results.add(video);
            }
        }
        notifyLog("Search for \"" + query + "\" returned " + results.size() + " result(s).");
        return results;
    }

    private void searchDockerPeers(String query) {
        for (String peerAddress : discoveredPeers) {
            executorService.submit(() -> requestPeerCatalog(peerAddress));
        }
    }

    private void requestPeerCatalog(String peerAddress) {
        String[] parts = peerAddress.split(":");
        String host = parts[0];
        int port = Integer.parseInt(parts[1]);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 2000);
            socket.setSoTimeout(5000);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());
            out.writeUTF("__CATALOG__");
            out.flush();
            long catalogSize = in.readLong();
            if (catalogSize > 0) {
                notifyLog("Peer " + peerAddress + " has " + catalogSize + " video(s)");
                for (int i = 0; i < catalogSize; i++) {
                    String entry = in.readUTF();
                    String[] entryParts = entry.split("\\|");
                    if (entryParts.length >= 4) {
                        String fileName = entryParts[0];
                        String hash = entryParts[1];
                        long size = Long.parseLong(entryParts[2]);
                        String source = PEER_DISPLAY_MAP.getOrDefault(peerAddress, peerAddress);
                        VideoInfo video = new VideoInfo(fileName, hash, size, source);
                        VideoInfo existing = findVideoByHash(hash);
                        if (existing != null) {
                            if (!existing.getSourcePeers().contains(source)) {
                                existing.addSourcePeer(source);
                                notifyVideoFound(existing);
                                notifyLog("Added new source for " + fileName + ": " + source);
                            }
                        } else {
                            availableVideos.add(video);
                            notifyVideoFound(video);
                            notifyLog("Found video: " + fileName + " (" + size + " bytes) from " + source);
                        }
                    }
                }
            } else if (catalogSize == 0) {
                notifyLog("Peer " + peerAddress + " has no videos");
            }
        } catch (Exception e) {
            notifyLog("Could not get catalog from " + peerAddress);
        }
    }

    public List<VideoInfo> getAvailableVideos() {
        return new ArrayList<>(availableVideos);
    }

    public StreamInfo startStream(VideoInfo video) {
        String sourceLabel = video.getSourcePeers().size() > 1
                ? "Swarm (" + video.getSourcePeers().size() + " peers)"
                : video.getSourcePeer();
        StreamInfo stream = new StreamInfo(video.getFileName(), sourceLabel, 100);
        activeStreams.add(stream);
        notifyStreamUpdated(stream);
        notifyLog("Started streaming: " + video.getFileName() + " from " + sourceLabel);
        executorService.submit(() -> downloadFromSwarm(video, stream));
        return stream;
    }

    private void downloadFromSwarm(VideoInfo video, StreamInfo stream) {
        List<String> validPeers = new ArrayList<>(video.getSourcePeers());
        if (validPeers.isEmpty()) {
            validPeers.add(video.getSourcePeer());
        }
        notifyLog("Starting swarm download with peers: " + validPeers);
        try {
            File outputFile = new File(bufferFolder != null ? bufferFolder : new File("."), video.getFileName());
            long fileSize = video.getFileSize();
            int chunkSize = 256 * 1024;
            int totalChunks = (int) Math.ceil((double) fileSize / chunkSize);
            stream.setTotalChunks(totalChunks);
            boolean[] receivedChunks = new boolean[totalChunks];
            int chunksReceivedCount = 0;
            notifyLog("Starting swarmed download: " + totalChunks + " chunks needed.");
            try (RandomAccessFile raf = new RandomAccessFile(outputFile, "rw")) {
                raf.setLength(fileSize);
                int peerIndex = 0;
                while (chunksReceivedCount < totalChunks) {
                    int chunkToRequest = -1;
                    for (int i = 0; i < totalChunks; i++) {
                        if (!receivedChunks[i]) {
                            chunkToRequest = i;
                            break;
                        }
                    }
                    if (chunkToRequest == -1)
                        break;
                    String currentPeer = validPeers.get(peerIndex % validPeers.size());
                    peerIndex++;
                    String connectionAddress = PEER_CONNECTION_MAP.getOrDefault(currentPeer, currentPeer);
                    String[] parts = connectionAddress.split(":");
                    String host = parts[0];
                    int port = Integer.parseInt(parts[1]);
                    try {
                        downloadSingleChunk(host, port, video.getFileName(), chunkToRequest, raf);
                        receivedChunks[chunkToRequest] = true;
                        chunksReceivedCount++;
                        stream.setCurrentChunk(chunksReceivedCount);
                        notifyStreamUpdated(stream);
                        if (chunksReceivedCount % 5 == 0) {
                            notifyLog("Swarm progress: " + (chunksReceivedCount * 100 / totalChunks) + "%");
                        }
                    } catch (IOException e) {
                        notifyLog("Failed to get chunk " + chunkToRequest + " from " + currentPeer);
                    }
                    if (chunksReceivedCount < totalChunks && !receivedChunks[chunkToRequest]) {
                        Thread.sleep(100);
                    }
                }
            }
            stream.setStatus(StreamInfo.Status.COMPLETED);
            notifyStreamUpdated(stream);
            notifyLog("Download completed: " + video.getFileName());
        } catch (Exception e) {
            notifyLog("Swarm download critical failure: " + e.getMessage());
            stream.setStatus(StreamInfo.Status.ERROR);
            notifyStreamUpdated(stream);
        }
    }

    private void downloadSingleChunk(String host, int port, String filename, int chunkIndex, RandomAccessFile raf)
            throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(10000);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());
            out.writeUTF("REQUEST_CHUNK|" + filename + "|" + chunkIndex);
            out.flush();
            String header = in.readUTF();
            if (header.startsWith("ERROR")) {
                throw new IOException("Server returned error for chunk " + chunkIndex);
            }
            String[] parts = header.split("\\|");
            int bytesToRead = Integer.parseInt(parts[2]);
            byte[] buffer = new byte[bytesToRead];
            int totalRead = 0;
            while (totalRead < bytesToRead) {
                int read = in.read(buffer, totalRead, bytesToRead - totalRead);
                if (read == -1)
                    break;
                totalRead += read;
            }
            long offset = (long) chunkIndex * (256 * 1024);
            raf.seek(offset);
            raf.write(buffer, 0, totalRead);
        }
    }

    public int getGlobalBufferPercent() {
        if (activeStreams.isEmpty())
            return 0;
        int totalProgress = 0;
        for (StreamInfo stream : activeStreams) {
            totalProgress += stream.getProgressPercent();
        }
        return totalProgress / activeStreams.size();
    }

    private void runDiscoveryBroadcaster() {
        try {
            Thread.sleep(2000);
            while (listening && connected) {
                sendDiscoveryBroadcast();
                Thread.sleep(10000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void sendDiscoveryBroadcast() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            byte[] data = buildDiscoveryMessage(DEFAULT_TTL, true, peerId);
            InetAddress broadcastAddress = InetAddress.getByName("255.255.255.255");
            DatagramPacket packet = new DatagramPacket(data, data.length, broadcastAddress, DISCOVERY_PORT);
            socket.send(packet);
        } catch (Exception e) {
            notifyLog("Failed to send discovery");
        }
    }

    private void listenForDiscovery() {
        byte[] buffer = new byte[1024];
        while (listening) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                discoverySocket.receive(packet);
                String peerAddress = packet.getAddress().getHostAddress();
                parseDiscoveryPacket(packet.getData(), packet.getLength(), peerAddress);
                if (!discoveredPeers.contains(peerAddress)) {
                    discoveredPeers.add(peerAddress);
                    notifyPeerDiscovered(peerAddress);
                    notifyLog("Discovered peer: " + peerAddress);
                }
            } catch (SocketTimeoutException e) {
            } catch (Exception e) {
            }
        }
    }

    private void listenForResponses() {
        try (DatagramSocket responseSocket = new DatagramSocket(DISCOVERY_PORT + 2)) {
            responseSocket.setSoTimeout(1000);
            byte[] buffer = new byte[1024];
            while (listening) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    responseSocket.receive(packet);
                    String peerAddress = packet.getAddress().getHostAddress();
                    parseDiscoveryPacket(packet.getData(), packet.getLength(), peerAddress);
                } catch (SocketTimeoutException e) {
                }
            }
        } catch (Exception e) {
        }
    }

    private void parseDiscoveryPacket(byte[] data, int length, String peerAddress) {
        if (length < 2)
            return;
        byte flags = data[0];
        byte ttl = data[1];
        int ttlValue = ttl & 0xFF;
        if (ttlValue <= 0)
            return;
        if (length > 2) {
            String payload = new String(data, 2, length - 2, StandardCharsets.UTF_8);
            boolean isDiscovery = (flags & 0x01) != 0;
            if (isDiscovery && !payload.equals(peerId)) {
                int newTTL = ttlValue - 1;
                if (newTTL > 0) {
                    rebroadcastDiscovery(newTTL, payload);
                }
            }
            if (payload.startsWith("CATALOG:") || payload.startsWith("RESULT:")) {
                String[] parts = payload.substring(payload.indexOf(':') + 1).split(":");
                if (parts.length >= 4) {
                    String fileName = parts[0];
                    String hash = parts[1];
                    long size = Long.parseLong(parts[2]);
                    String source = parts[3];
                    VideoInfo video = new VideoInfo(fileName, hash, size, source);
                    VideoInfo existing = findVideoByHash(hash);
                    if (existing != null) {
                        if (!existing.getSourcePeers().contains(source)) {
                            existing.addSourcePeer(source);
                            notifyVideoFound(existing);
                            notifyLog("Added new source for " + fileName + ": " + source);
                        }
                    } else {
                        availableVideos.add(video);
                        notifyVideoFound(video);
                        notifyLog("Found video from peer: " + fileName + " at " + source);
                    }
                }
            }
        }
    }

    private VideoInfo findVideoByHash(String hash) {
        for (VideoInfo v : availableVideos) {
            if (v.getFileHash().equals(hash)) {
                return v;
            }
        }
        return null;
    }

    private byte[] buildDiscoveryMessage(int ttl, boolean broadcastFlag, String peerId) {
        byte flags = broadcastFlag ? (byte) 0x01 : 0x00;
        byte ttlByte = (byte) ttl;
        byte[] peerBytes = peerId.getBytes(StandardCharsets.UTF_8);
        byte[] msg = new byte[2 + peerBytes.length];
        msg[0] = flags;
        msg[1] = ttlByte;
        System.arraycopy(peerBytes, 0, msg, 2, peerBytes.length);
        return msg;
    }

    private void rebroadcastDiscovery(int ttl, String payload) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            byte[] data = buildDiscoveryMessage(ttl, true, payload);
            InetAddress broadcastAddress = InetAddress.getByName("255.255.255.255");
            DatagramPacket packet = new DatagramPacket(data, data.length, broadcastAddress, DISCOVERY_PORT);
            socket.send(packet);
        } catch (Exception e) {
        }
    }

    private void scanVideosInFolder(File folder) {
        File[] files = folder.listFiles();
        if (files == null)
            return;
        for (File file : files) {
            String name = file.getName().toLowerCase();
            if (file.isFile() && (name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".avi"))) {
                VideoInfo video = new VideoInfo(
                        file.getName(),
                        "hash-" + file.getName().hashCode(),
                        file.length(),
                        "localhost");
                if (!availableVideos.contains(video)) {
                    availableVideos.add(video);
                    notifyVideoFound(video);
                }
            }
        }
    }

    private void notifyConnectionStateChanged(boolean connected) {
        for (NetworkListener listener : listeners) {
            listener.onConnectionStateChanged(connected);
        }
    }

    private void notifyPeerDiscovered(String peerAddress) {
        for (NetworkListener listener : listeners) {
            listener.onPeerDiscovered(peerAddress);
        }
    }

    private void notifyVideoFound(VideoInfo video) {
        for (NetworkListener listener : listeners) {
            listener.onVideoFound(video);
        }
    }

    private void notifyStreamUpdated(StreamInfo stream) {
        for (NetworkListener listener : listeners) {
            listener.onStreamUpdated(stream);
        }
    }

    private void notifyLog(String message) {
        for (NetworkListener listener : listeners) {
            listener.onLogMessage(message);
        }
    }
}
