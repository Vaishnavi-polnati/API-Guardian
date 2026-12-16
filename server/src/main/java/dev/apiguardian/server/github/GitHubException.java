package dev.apiguardian.server.github;

/** A GitHub call failed. The message is fixed text: never a response body, token or key. status is 0 for I/O failures and local validation. */
public class GitHubException extends RuntimeException {

    private final int status;

    public GitHubException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
