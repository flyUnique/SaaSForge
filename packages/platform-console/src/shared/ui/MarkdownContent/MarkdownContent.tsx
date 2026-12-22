import { memo } from 'react';
import ReactMarkdown from 'react-markdown';
import type { Components } from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { safeContentUrl } from '../../utils/safeContentUrl';
import './markdown-content.css';

const components: Components = {
  a: ({ href, children }) => href ? <a href={href} target="_blank" rel="noopener noreferrer">{children}</a> : <span>{children}</span>,
  // Files retain their explicit authorized preview flow; Markdown must not load remote images.
  img: ({ alt }) => <span className="markdown-image-label">[图片{alt ? `：${alt}` : ''}]</span>,
  table: ({ children }) => <div className="markdown-table" tabIndex={0} aria-label="Markdown 表格"><table>{children}</table></div>,
  pre: ({ children }) => <pre tabIndex={0}>{children}</pre>
};

export const MarkdownContent = memo(function MarkdownContent({ text }: { text: string }) {
  return <div className="markdown-content"><ReactMarkdown skipHtml remarkPlugins={[remarkGfm]} transformLinkUri={safeContentUrl} components={components}>{text}</ReactMarkdown></div>;
});
