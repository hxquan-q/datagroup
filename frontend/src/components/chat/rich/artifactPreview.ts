import createDOMPurify from "dompurify";

const csp = [
  "default-src 'none'",
  "script-src 'none'",
  "style-src 'unsafe-inline'",
  "img-src data:",
  "connect-src 'none'",
  "frame-src 'none'",
  "object-src 'none'",
  "form-action 'none'",
  "base-uri 'none'",
].join("; ");

export function createArtifactPreview(code: string): string {
  // Parse in a template-owned document with no browsing context so that model
  // markup cannot load resources even while it is being sanitized.
  const inert = document.createElement("template").content.ownerDocument;
  const modelDocument = inert.implementation.createHTMLDocument();
  modelDocument.open();
  modelDocument.write(code);
  modelDocument.close();

  const purifier = createDOMPurify();
  purifier.addHook("uponSanitizeAttribute", (node, attr) => {
    // A srcdoc anchor can navigate even with CSP. Keep fragment references
    // only on non-navigating SVG elements (e.g. symbols and gradients).
    if (attr.attrName === "href" || attr.attrName === "xlink:href") {
      if (
        node.localName === "a" ||
        node.namespaceURI !== "http://www.w3.org/2000/svg" ||
        !attr.attrValue.startsWith("#")
      ) {
        attr.keepAttr = false;
      }
    }
    if (attr.attrName === "src" && !/^data:image\//i.test(attr.attrValue)) {
      attr.keepAttr = false;
    }
  });

  const html = purifier.sanitize(modelDocument.documentElement, {
    WHOLE_DOCUMENT: true,
    RETURN_DOM: true,
    USE_PROFILES: { html: true, svg: true, svgFilters: true },
    ADD_TAGS: ["use"],
    FORBID_TAGS: ["base", "embed", "form", "frame", "iframe", "link", "meta", "object", "set"],
    FORBID_ATTR: [
      "action",
      "attributionsrc",
      "download",
      "formaction",
      "ping",
      "poster",
      "srcset",
      "target",
    ],
  });

  // The sanitized tree stays detached; only the sandboxed iframe parses it.
  const doc = html.ownerDocument;
  const head =
    html.querySelector("head") ?? html.insertBefore(doc.createElement("head"), html.firstChild);
  const policy = doc.createElement("meta");
  policy.httpEquiv = "Content-Security-Policy";
  policy.content = csp;
  const referrer = doc.createElement("meta");
  referrer.name = "referrer";
  referrer.content = "no-referrer";
  head.prepend(policy, referrer);
  return `<!doctype html>${html.outerHTML}`;
}
