(function () {
    "use strict";
    const article = document.getElementById("article");
    let keys = [];
    let sections = new Map();

    // Remember the first visible block and its offset, even if an edit above it changes height.
    function bookmark() {
        const blocks = article.children;
        const y = window.scrollY;
        if (y < 1 || !blocks.length) return () => window.scrollTo(0, 0);
        const bottom = document.documentElement.scrollHeight - innerHeight - y < 2;
        let lo = 0, hi = blocks.length;
        while (lo < hi) {
            const mid = (lo + hi) >> 1;
            if (blocks[mid].getBoundingClientRect().bottom <= 0) lo = mid + 1;
            else hi = mid;
        }
        const anchor = blocks[lo];
        const top = anchor && anchor.getBoundingClientRect().top;
        return function () {
            if (bottom) window.scrollTo(0, document.documentElement.scrollHeight);
            else if (anchor && article.contains(anchor))
                window.scrollBy(0, anchor.getBoundingClientRect().top - top);
            else window.scrollTo(0, y);
        };
    }

    // Keep the reading block in view when a wider pane reflows earlier paragraphs.
    let readingPosition;
    window.addEventListener("scroll", () => { readingPosition = bookmark(); });
    window.addEventListener("resize", () => {
        if (readingPosition) readingPosition();
    });

    function render(nodes) {
        const restore = bookmark();
        for (const el of nodes) {
            if (!article.contains(el) || !el.classList.contains("pending")) continue;
            el.classList.remove("pending");
            renderLinkNoteMath(el);
        }
        restore();
    }

    // Long notes may contain thousands of formulas. Typeset the viewport and its neighbors.
    const observer = typeof IntersectionObserver === "function" ? new IntersectionObserver(entries => {
        const visible = [];
        for (const entry of entries) {
            if (!entry.isIntersecting) continue;
            observer.unobserve(entry.target);
            visible.push(entry.target);
        }
        if (visible.length) render(visible);
    }, {rootMargin:"800px 0px"}) : null;

    function indexHeadings() {
        sections = new Map();
        for (const heading of article.querySelectorAll("h1,h2,h3,h4,h5,h6")) {
            const slug = heading.textContent.trim().toLowerCase()
                .replace(/[^\w\u3400-\u9fff\u00c0-\u02af\u0370-\u03ff\s-]/g, "").replace(/\s+/g,"-");
            let key = slug, count = 0;
            while (sections.has(key)) key = slug + "-" + (++count);
            sections.set(key, heading);
        }
        for (const link of article.querySelectorAll("a[data-section]")) {
            let key = link.getAttribute("data-section");
            try { key = decodeURIComponent(key); } catch (ignored) {}
            const target = sections.get(key.toLowerCase());
            link.onclick = event => {
                event.preventDefault();
                if (target) target.scrollIntoView();
            };
            if (target) link.setAttribute("data-resolved","true");
            else link.removeAttribute("data-resolved");
        }
    }

    return function update(html, reset) {
        const template = document.createElement("template");
        template.innerHTML = html;
        const children = Array.from(template.content.children);
        const nextKeys = children.map(el => el.outerHTML);
        let first = 0, suffix = 0;
        if (!reset) {
            while (first < keys.length && first < nextKeys.length && keys[first] === nextKeys[first]) first++;
            if (first === keys.length && first === nextKeys.length) return;
            while (suffix < keys.length-first && suffix < nextKeys.length-first &&
                keys[keys.length-1-suffix] === nextKeys[nextKeys.length-1-suffix]) suffix++;
        }
        const restore = reset ? () => window.scrollTo(0,0) : bookmark();
        const fragment = document.createDocumentFragment();
        for (let i = first; i < children.length-suffix; i++) fragment.appendChild(children[i]);
        for (const table of Array.from(fragment.querySelectorAll("table"))) {
            const box = document.createElement("div");
            box.className = "table-scroll";
            table.parentNode.insertBefore(box, table);
            box.appendChild(table);
        }
        const math = fragment.querySelectorAll(".math-inline,.math-display");
        const lazy = observer && math.length > 100;
        for (const el of math) {
            if (lazy) el.classList.add("pending");
            else renderLinkNoteMath(el);
        }
        if (reset) {
            readingPosition = null;
            if (observer) observer.disconnect();
        }
        for (let n = keys.length-first-suffix; n > 0; n--) {
            const removed = article.children[first];
            if (!reset && observer) {
                for (const el of removed.querySelectorAll(".pending")) observer.unobserve(el);
            }
            removed.remove();
        }
        article.insertBefore(fragment, article.children[first] || null);
        keys = nextKeys;
        indexHeadings();
        restore();
        if (lazy) for (const el of math) observer.observe(el);
    };
})()
