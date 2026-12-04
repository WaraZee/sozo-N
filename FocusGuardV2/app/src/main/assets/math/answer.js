(() => {
    if (typeof window.katex?.render !== "function") return;
    const inline = [];
    for (const element of document.querySelectorAll(".math")) {
        const source = element.textContent;
        try {
            window.katex.render(source, element, {
                displayMode: element.classList.contains("math-display"),
                trust: false,
                throwOnError: true,
                output: "htmlAndMathml",
                maxExpand: 200,
                maxSize: 12,
            });
            if (!element.classList.contains("math-display")) inline.push(element);
        } catch (_) {
            element.textContent = source;
            element.classList.add("math-invalid");
        }
    }
    const fitInline = () => {
        for (const element of inline) {
            const available = element.parentElement.clientWidth || document.body.clientWidth;
            const width = element.firstElementChild.getBoundingClientRect().width;
            element.classList.toggle("math-wide", width > available);
        }
    };
    fitInline();
    document.fonts.ready.then(() => {
        fitInline();
        document.body.dataset.mathReady = "true";
    });
    window.addEventListener("resize", fitInline);
})();
