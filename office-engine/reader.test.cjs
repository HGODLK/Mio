// 使用构建产出的引擎，模拟位图解码乱序完成，不依赖模拟器。
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const dist = path.join(__dirname, "build/engine", process.argv[2] || "x86_64", "assets/dist");
const app = {
    console: {log() {}, debug() {}},
    map: {slideShowPresenter: {}, getCurrentPartNumber: () => 0, fire() {}},
    activeDocument: {activeLayout: {viewedRectangle: {}}},
};
const context = vm.createContext({SlideShow: {}, app});
context.window = context;
for (const name of ["src/slideshow/SlideCache.js", "src/slideshow/LayerDrawing.js", "mio-reader.js"]) {
    vm.runInContext(fs.readFileSync(path.join(dist, name), "utf8"), context);
}
const proto = context.SlideShow.LayerDrawing.prototype;
const elements = new Map();
const drawn = [];
const engine = Object.assign(Object.create(proto), {
    cachedDrawPages: new Map(), compressedSlideCache: new Map(),
    slideCache: new context.SlideShow.SlideCache(),
    offscreenCanvas: {transferToImageBitmap: () => drawn.slice()},
    getSlideInfo: () => ({empty: false}),
    helper: {getAnimatedElement: (_, id) => elements.get(id)},
    composeLayers(hash) { drawn.length = 0; this.drawDrawPage(hash); },
    drawBitmap(info) { drawn.push(info.id); },
});

// 首张幻灯片有 4 个静态层和 24 个动画层，标题等最后 5 层先到达。
const ids = [0,64,0,...Array.from({length:17}, (_,i)=>66+i),0,84,0,86,87,88,89,90];
function send(hash, index, id, valid = true) {
    const image = {type: "png", id: index};
    if (id) elements.set(id, {
        updateAnimationInfo(info) { this.info = info; },
        isValid() { return !!this.info?.content.data; },
        renderLayer() { drawn.push(this.info.content.id); },
    });
    engine.handleDrawPageLayerMsg({
        slideHash:hash, index, type:id ? "animated" : "bitmap",
        content:id ? {type:"bitmap", hash:id, content:image} : image,
    }, valid ? {src:"test"} : null);
}
function cover(hash) {
    for (const i of [...ids.keys()].slice(23).concat([...ids.keys()].slice(0,23))) send(hash,i,ids[i]);
    return engine.cachedDrawPages.get(hash);
}
assert.equal(cover("baseline").length,23);
context.mioControls.play();
context.document = {getElementById:()=>null, body:{classList:{remove(){}}}};
context.requestAnimationFrame = () => {};
context.mioControls.stop();
context.mioControls.play();
drawn.length = 0;
const layers = cover("cover");
assert.equal(layers.length,28);
assert.equal(layers.filter(l=>l.type==="animated").length,24);
assert.deepEqual(Array.from(layers,l=>l.content.hash || 0), ids);
engine.requestedSlideHash = "cover";
engine.cacheAndNotify();
assert.deepEqual(engine.slideCache.get("cover"), [...ids.keys()]);
send("second",0,101);
send("cover",0,0);
send("cover",24,87);
send("cover",0,0,false);
assert.equal(layers.length,28);
assert.equal(engine.cachedDrawPages.get("second").length,1);
engine.composeLayers("cover");
assert.deepEqual(drawn,[...ids.keys()]);
engine.cachedDrawPages.clear();
send("cover",0,0);
assert.equal(engine.cachedDrawPages.get("cover").length,1);
console.log("OK: 23 -> 28 layers, 24 animated, ordered first frame, replay, duplicates and reset");
