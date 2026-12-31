package dev.sanad.library;

/** The file can't be used. The message is shown to the user. */
public class InvalidDocumentException extends RuntimeException {

    public InvalidDocumentException(String message) {
        super(message);
    }
}
