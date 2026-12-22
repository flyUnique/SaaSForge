package io.saasforge.notification.application;

public interface MarkdownMessageBodyRenderer {

    String toSafeHtml(String markdown);

    String toSafeMarkdown(String markdown);
}
