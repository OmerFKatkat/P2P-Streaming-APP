public class VideoInfo {
    private String fileName;
    private String fileHash;
    private long fileSize;
    private final java.util.Set<String> sourcePeers = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public VideoInfo(String fileName, String fileHash, long fileSize, String sourcePeer) {
        this.fileName = fileName;
        this.fileHash = fileHash;
        this.fileSize = fileSize;
        this.sourcePeers.add(sourcePeer);
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getFileHash() {
        return fileHash;
    }

    public void setFileHash(String fileHash) {
        this.fileHash = fileHash;
    }

    public long getFileSize() {
        return fileSize;
    }

    public void setFileSize(long fileSize) {
        this.fileSize = fileSize;
    }

    public String getSourcePeer() {
        if (sourcePeers.isEmpty())
            return "Unknown";
        return sourcePeers.iterator().next();
    }

    public java.util.Set<String> getSourcePeers() {
        return sourcePeers;
    }

    public void addSourcePeer(String sourcePeer) {
        this.sourcePeers.add(sourcePeer);
    }

    public void setSourcePeer(String sourcePeer) {
        this.sourcePeers.clear();
        this.sourcePeers.add(sourcePeer);
    }

    @Override
    public String toString() {
        if (sourcePeers.size() > 1) {
            return fileName + " (" + sourcePeers.size() + " sources)";
        }
        return fileName;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj)
            return true;
        if (obj == null || getClass() != obj.getClass())
            return false;
        VideoInfo videoInfo = (VideoInfo) obj;
        return fileHash != null && fileHash.equals(videoInfo.fileHash);
    }

    @Override
    public int hashCode() {
        return fileHash != null ? fileHash.hashCode() : 0;
    }
}
