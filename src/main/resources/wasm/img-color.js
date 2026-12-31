window.__RENDER_READY__ = (async () => {
    const response = await fetch(document.currentScript.dataset.banner);
    if (!response.ok) throw new Error('Missing banner');
    const image = await response.arrayBuffer();
    const moduleBytes = Uint8Array.from(atob('__WASM_BASE64__'), c => c.charCodeAt(0)).buffer;
    const source = new Blob(['onmessage = ', extractColor.toString()], { type: 'text/javascript' });
    const url = URL.createObjectURL(source);
    const worker = new Worker(url);
    let timer;
    try {
        const color = await new Promise((resolve, reject) => {
            timer = setTimeout(() => reject(new Error('Color timeout')), __TIMEOUT_MS__);
            worker.onerror = () => reject(new Error('Color worker failed'));
            worker.onmessage = event => resolve(event.data);
            worker.postMessage({image, moduleBytes}, [image, moduleBytes]);
        });
        if (!/^#[0-9a-f]{6}$/i.test(color)) throw new Error('Invalid color');
        document.documentElement.style.setProperty('--banner-color', color);
    } finally {
        clearTimeout(timer);
        worker.terminate();
        URL.revokeObjectURL(url);
    }

    function extractColor({data: {image, moduleBytes}}) {
        const module = new WebAssembly.Module(moduleBytes);
        const wasm = new WebAssembly.Instance(module, {
            __wbindgen_placeholder__: {
                __wbg_rgb_new: ptr => ptr,
                __wbg___wbindgen_throw_dd24417ed36fc46e() { throw new Error('img-color failed'); },
                __wbindgen_init_externref_table() {
                    const table = wasm.__wbindgen_externrefs;
                    const offset = table.grow(4);
                    table.set(0, undefined);
                    [undefined, null, true, false].forEach((v, i) => table.set(offset + i, v));
                }
            }
        }).exports;
        wasm.__wbindgen_start();
        const src = wasm.__wbindgen_malloc(image.byteLength, 1);
        new Uint8Array(wasm.memory.buffer, src, image.byteLength).set(new Uint8Array(image));
        const [colors, length] = wasm.call_core(src, image.byteLength, 5);
        if (!colors || length < 1 || length > 5) throw new Error('Missing color');
        const first = new DataView(wasm.memory.buffer).getUint32(colors, true);
        const [hex, size] = wasm.rgb_to_hex(wasm.__wbindgen_externrefs.get(first));
        if (size !== 7) throw new Error('Invalid color length');
        postMessage(new TextDecoder().decode(new Uint8Array(wasm.memory.buffer, hex, size)));
    }
})();
