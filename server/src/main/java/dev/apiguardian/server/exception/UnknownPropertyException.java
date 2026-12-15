package dev.apiguardian.server.exception;

/** A JSON body named a property the request does not have. Only the (clipped) name is kept, never a value. */
public class UnknownPropertyException extends IllegalArgumentException {

    public UnknownPropertyException(String property) {
        super("Unknown property '" + (property.length() > 40 ? property.substring(0, 40) + "..." : property)
                .replaceAll("\\p{Cntrl}", "?") + "'");
    }
}
