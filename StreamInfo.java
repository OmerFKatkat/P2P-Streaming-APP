public class StreamInfo {

    public enum Status {
        PENDING("Pending"),
        STREAMING("Streaming"),
        COMPLETED("Completed"),
        ERROR("Error");

        private final String displayName;

        Status(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String toString() {
            return displayName;
        }
    }

    private String videoName;
    private String sourcePeer;
    private int currentChunk;
    private int totalChunks;
    private Status status;
    private boolean playbackStarted;

    public StreamInfo(String videoName, String sourcePeer, int totalChunks) {
        this.videoName = videoName;
        this.sourcePeer = sourcePeer;
        this.currentChunk = 0;
        this.totalChunks = totalChunks;
        this.status = Status.PENDING;
        this.playbackStarted = false;
    }

    public String getVideoName() {
        return videoName;
    }

    public void setVideoName(String videoName) {
        this.videoName = videoName;
    }

    public String getSourcePeer() {
        return sourcePeer;
    }

    public void setSourcePeer(String sourcePeer) {
        this.sourcePeer = sourcePeer;
    }

    public int getCurrentChunk() {
        return currentChunk;
    }

    public void setCurrentChunk(int currentChunk) {
        this.currentChunk = currentChunk;
        if (currentChunk >= totalChunks) {
            this.status = Status.COMPLETED;
        } else if (currentChunk > 0) {
            this.status = Status.STREAMING;
        }
    }

    public int getTotalChunks() {
        return totalChunks;
    }

    public void setTotalChunks(int totalChunks) {
        this.totalChunks = totalChunks;
    }

    public int getProgressPercent() {
        if (totalChunks == 0)
            return 0;
        return (int) ((currentChunk * 100.0) / totalChunks);
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public boolean isPlaybackStarted() {
        return playbackStarted;
    }

    public void setPlaybackStarted(boolean playbackStarted) {
        this.playbackStarted = playbackStarted;
    }
}
