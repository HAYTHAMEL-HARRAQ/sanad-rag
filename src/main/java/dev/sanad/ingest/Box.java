package dev.sanad.ingest;

/** Rectangle in PDF points, origin at the top left of the page. */
public record Box(float x, float y, float width, float height) {

    public Box union(Box other) {
        float left = Math.min(x, other.x);
        float top = Math.min(y, other.y);
        float right = Math.max(x + width, other.x + other.width);
        float bottom = Math.max(y + height, other.y + other.height);
        return new Box(left, top, right - left, bottom - top);
    }
}
