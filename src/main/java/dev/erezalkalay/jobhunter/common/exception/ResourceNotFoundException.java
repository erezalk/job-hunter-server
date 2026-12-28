package dev.erezalkalay.jobhunter.common.exception;

public class ResourceNotFoundException extends RuntimeException {

    // Optional machine-readable code, so an integration client can tell a
    // missing resource from an unknown route (both are 404).
    private final String code;

    public ResourceNotFoundException(String message) {
        this(message, null);
    }

    public ResourceNotFoundException(String message, String code) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static ResourceNotFoundException of(String resource, Object id) {
        return new ResourceNotFoundException(resource + " with id " + id + " not found");
    }
}
