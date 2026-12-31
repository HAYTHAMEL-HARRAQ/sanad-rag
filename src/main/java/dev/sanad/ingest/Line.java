package dev.sanad.ingest;

/** One line of text in reading order, with its place on the page. */
public record Line(String text, Box box) {
}
