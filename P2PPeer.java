import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

public class P2PPeer {

    private static final int DISCOVERY_PORT = 50000;
    private static final int CHUNK_SERVER_PORT = 5001;
    private static final int CHUNK_SIZE = 256 * 1024;
    private static final int DEFAULT_TTL = 5;

    private final String peerName;
    private final File videoFolder;
    private final Map<String, VideoInfo> videoCatalog = new ConcurrentHashMap<>();
    private final Set<String> knownPeers = ConcurrentHashMap.newKeySet();
    private volatile boolean running = true;
    private DatagramSocket discoverySocket;
    private ServerSocket chunkServerSocket;
    private ExecutorService executorService;

    public P2PPeer(String peerName, File videoFolder) {
        this.peerName = peerName;
        this.videoFolder = videoFolder;
        this.executorService = Executors.newCachedThreadPool();
    }

    public void start() {
        log("Starting P2P Peer: " + peerName);
        log("Video folder: " + videoFolder.getAbsolutePath());
        scanVideos();
        executorService.submit(this::runDiscoveryListener);
        executorService.submit(this::runDiscoveryBroadcaster);
        executorService.submit(this::runChunkServer);
        log("Peer started successfully. Listening on ports " + DISCOVERY_PORT + " (UDP) and " + CHUNK_SERVER_PORT
                + " (TCP)");
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown));
        try {
            while (running) {
                Thread.sleep(1000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void scanVideos() {
        File[] files = videoFolder.listFiles();
        if (files == null)
            return;
        Set<String> videoExtensions = Set.of(".mp4", ".avi", ".mkv", ".mpeg4", ".mov", ".wmv");
        for (File file : files) {
            if (file.isFile()) {
                String name = file.getName().toLowerCase();
                for (String ext : videoExtensions) {
                    if (name.endsWith(ext)) {
                        try {
                            String hash = computeFileHash(file);
                            VideoInfo video = new VideoInfo(file.getName(), hash, file.length(), peerName);
                            videoCatalog.put(hash, video);
                            log("Found video: " + file.getName() + " (hash: " + hash.substring(0, 8) + "...)");
                        } catch (Exception e) {
                            log("ERROR: Failed to hash video " + file.getName());
                        }
                        break;
                    }
                }
            }
        }
        log("Total videos in catalog: " + videoCatalog.size());
    }

    private String computeFileHash(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = fis.read(buffer)) != -1) {
                md.update(buffer, 0, bytesRead);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private void runDiscoveryListener() {
        try {
            discoverySocket = new DatagramSocket(DISCOVERY_PORT);
            discoverySocket.setBroadcast(true);
            byte[] buffer = new byte[1024];
            log("Discovery listener started on UDP port " + DISCOVERY_PORT);
            while (running) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    discoverySocket.receive(packet);
                    String senderIp = packet.getAddress().getHostAddress();
                    handleDiscoveryPacket(packet.getData(), packet.getLength(), senderIp, packet.getPort());
                } catch (SocketException e) {
                    if (running)
                        log("Discovery socket error");
                }
            }
        } catch (Exception e) {
            log("ERROR: Discovery listener failed");
        }
    }

    private void handleDiscoveryPacket(byte[] data, int length, String senderIp, int senderPort) {
        if (length < 2)
            return;
        byte flags = data[0];
        byte ttl = data[1];
        int ttlValue = ttl & 0xFF;
        if (ttlValue <= 0)
            return;
        String payload = "";
        if (length > 2) {
            payload = new String(data, 2, length - 2, StandardCharsets.UTF_8);
        }
        boolean isDiscovery = (flags & 0x01) != 0;
        boolean isSearch = (flags & 0x02) != 0;
        if (isDiscovery) {
            if (!knownPeers.contains(senderIp) && !payload.equals(peerName)) {
                knownPeers.add(senderIp);
                log("Discovered peer: " + payload + " at " + senderIp);
                sendCatalogToPeer(senderIp);
                int newTTL = ttlValue - 1;
                if (newTTL > 0) {
                    rebroadcastDiscovery(newTTL, payload);
                }
            }
        } else if (isSearch) {
            handleSearchQuery(payload, senderIp, senderPort);
        }
    }

    private void runDiscoveryBroadcaster() {
        try {
            Thread.sleep(2000);
            while (running) {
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
            byte[] data = buildMessage((byte) 0x01, DEFAULT_TTL, peerName);
            InetAddress broadcastAddr = InetAddress.getByName("255.255.255.255");
            DatagramPacket packet = new DatagramPacket(data, data.length, broadcastAddr, DISCOVERY_PORT);
            socket.send(packet);
        } catch (Exception e) {
            log("ERROR: Failed to send discovery broadcast");
        }
    }

    private void sendCatalogToPeer(String peerIp) {
        for (VideoInfo video : videoCatalog.values()) {
            try (DatagramSocket socket = new DatagramSocket()) {
                String catalogEntry = "CATALOG:" + video.getFileName() + ":" + video.getFileHash() + ":"
                        + video.getFileSize() + ":" + peerName;
                byte[] data = buildMessage((byte) 0x04, DEFAULT_TTL, catalogEntry);
                InetAddress peerAddr = InetAddress.getByName(peerIp);
                DatagramPacket packet = new DatagramPacket(data, data.length, peerAddr, DISCOVERY_PORT);
                socket.send(packet);
            } catch (Exception e) {
                log("ERROR: Failed to send catalog to " + peerIp);
            }
        }
    }

    private void handleSearchQuery(String query, String senderIp, int senderPort) {
        log("Received search query: \"" + query + "\" from " + senderIp);
        String lowerQuery = query.toLowerCase();
        List<VideoInfo> matches = new ArrayList<>();
        for (VideoInfo video : videoCatalog.values()) {
            if (video.getFileName().toLowerCase().contains(lowerQuery)) {
                matches.add(video);
            }
        }
        if (!matches.isEmpty()) {
            log("Found " + matches.size() + " matches for query \"" + query + "\"");
            for (VideoInfo video : matches) {
                try (DatagramSocket socket = new DatagramSocket()) {
                    String response = "RESULT:" + video.getFileName() + ":" + video.getFileHash() + ":"
                            + video.getFileSize() + ":" + getLocalIp();
                    byte[] data = buildMessage((byte) 0x04, DEFAULT_TTL, response);
                    InetAddress addr = InetAddress.getByName(senderIp);
                    DatagramPacket packet = new DatagramPacket(data, data.length, addr, DISCOVERY_PORT);
                    socket.send(packet);
                    log("Sent search result: " + video.getFileName() + " to " + senderIp);
                } catch (Exception e) {
                    log("ERROR: Failed to send search response");
                }
            }
        }
    }

    private void runChunkServer() {
        try {
            chunkServerSocket = new ServerSocket(CHUNK_SERVER_PORT);
            log("Chunk server started on TCP port " + CHUNK_SERVER_PORT);
            while (running) {
                try {
                    Socket clientSocket = chunkServerSocket.accept();
                    log("Client connected from " + clientSocket.getInetAddress().getHostAddress());
                    executorService.submit(() -> handleChunkRequest(clientSocket));
                } catch (SocketException e) {
                    if (running)
                        log("Chunk server socket error");
                }
            }
        } catch (Exception e) {
            log("ERROR: Chunk server failed");
        }
    }

    private void handleChunkRequest(Socket clientSocket) {
        try (DataInputStream in = new DataInputStream(clientSocket.getInputStream());
                DataOutputStream out = new DataOutputStream(clientSocket.getOutputStream())) {
            String request = in.readUTF();
            log("Chunk request: " + request);
            if ("__CATALOG__".equals(request)) {
                handleCatalogRequest(out);
                return;
            }
            if (request.startsWith("REQUEST_CHUNK|")) {
                handleSpecificChunkRequest(request, out);
                return;
            }
            log("ERROR: Unknown request format: " + request);
        } catch (Exception e) {
            log("ERROR: Chunk transfer failed");
        } finally {
            try {
                clientSocket.close();
            } catch (IOException e) {
            }
        }
    }

    private void handleSpecificChunkRequest(String request, DataOutputStream out) throws IOException {
        String[] parts = request.split("\\|");
        String filename = parts[1];
        int chunkIndex = Integer.parseInt(parts[2]);
        File videoFile = new File(videoFolder, filename);
        if (!videoFile.exists()) {
            VideoInfo v = videoCatalog.get(filename);
            if (v != null)
                videoFile = new File(videoFolder, v.getFileName());
        }
        if (!videoFile.exists() || !videoFile.isFile()) {
            log("ERROR: Requested video chunk not found: " + filename);
            out.writeUTF("ERROR");
            return;
        }
        try (RandomAccessFile raf = new RandomAccessFile(videoFile, "r")) {
            long offset = (long) chunkIndex * CHUNK_SIZE;
            raf.seek(offset);
            byte[] buffer = new byte[CHUNK_SIZE];
            int bytesRead = raf.read(buffer);
            out.writeUTF("CHUNK_DATA|" + chunkIndex + "|" + bytesRead);
            out.write(buffer, 0, bytesRead);
            out.flush();
            log("Sent chunk " + chunkIndex + " of " + filename + " (" + bytesRead + " bytes)");
        }
    }

    private void handleCatalogRequest(DataOutputStream out) throws IOException {
        log("Handling catalog request");
        int catalogSize = videoCatalog.size();
        out.writeLong(catalogSize);
        out.flush();
        for (VideoInfo video : videoCatalog.values()) {
            String entry = video.getFileName() + "|" + video.getFileHash() + "|" + video.getFileSize() + "|" + peerName;
            out.writeUTF(entry);
            log("Sent catalog entry: " + video.getFileName());
        }
        out.flush();
        log("Catalog sent: " + catalogSize + " videos");
    }

    private byte[] buildMessage(byte flags, int ttl, String payload) {
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        byte[] msg = new byte[2 + payloadBytes.length];
        msg[0] = flags;
        msg[1] = (byte) ttl;
        System.arraycopy(payloadBytes, 0, msg, 2, payloadBytes.length);
        return msg;
    }

    private void rebroadcastDiscovery(int ttl, String payload) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            byte[] data = buildMessage((byte) 0x01, ttl, payload);
            InetAddress broadcastAddr = InetAddress.getByName("255.255.255.255");
            DatagramPacket packet = new DatagramPacket(data, data.length, broadcastAddr, DISCOVERY_PORT);
            socket.send(packet);
        } catch (Exception e) {
        }
    }

    private String getLocalIp() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }

    private void log(String message) {
        String timestamp = java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
        System.out.println("[" + timestamp + "] [" + peerName + "] " + message);
    }

    private void shutdown() {
        log("Shutting down...");
        running = false;
        try {
            if (discoverySocket != null && !discoverySocket.isClosed())
                discoverySocket.close();
            if (chunkServerSocket != null && !chunkServerSocket.isClosed())
                chunkServerSocket.close();
            executorService.shutdownNow();
        } catch (Exception e) {
        }
        log("Shutdown complete.");
    }

    public static void main(String[] args) {
        String videoFolderPath = args.length > 0 ? args[0] : "/videos";
        String peerName = args.length > 1 ? args[1] : "peer-" + System.currentTimeMillis();
        File videoFolder = new File(videoFolderPath);
        P2PPeer peer = new P2PPeer(peerName, videoFolder);
        peer.start();
    }
}
