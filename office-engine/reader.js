// 宿主只发送选区、复制和演示操作，不向引擎转发键盘输入。
(() => {
    let saved, request, text = null;
    // 解码完成顺序可能不同于叠放顺序。引擎遇到编号 0 会重置整页，
    // 因此按已接收数量调用原处理器，再用原始编号排列它生成的图层。
    const installed = new WeakSet();
    function installLayerOrder() {
        const proto = window.SlideShow?.LayerDrawing?.prototype;
        if (!proto || installed.has(proto)) return;
        const receive = proto.handleDrawPageLayerMsg;
        const finish = proto.cacheAndNotify;
        if (!receive || !finish || !proto.composeLayers) return;
        installed.add(proto);
        // 跟随引擎的页面数组生命周期，缓存失效或重新放映时不复用旧图层。
        const indices = new WeakMap();
        const reordered = new WeakSet();
        proto.handleDrawPageLayerMsg = function(info, img) {
            const {slideHash, index} = info;
            if (!Number.isInteger(index) || index < 0) return receive.call(this, info, img);
            const count = this.cachedDrawPages.get(slideHash)?.length ?? 0;
            receive.call(this, index === count ? info : {...info, index: count}, img);
            const layers = this.cachedDrawPages.get(slideHash);
            if (!layers || layers.length !== count + 1) return;
            const layer = layers[count];
            indices.set(layer, index);
            if (!count || indices.get(layers[count - 1]) < index) return;
            layers.pop();
            let at = count;
            while (at && indices.get(layers[at - 1]) >= index) at--;
            layers.splice(at, indices.get(layers[at]) === index ? 1 : 0, layer);
            reordered.add(layers);
        };
        proto.cacheAndNotify = function() {
            const hash = this.requestedSlideHash;
            const layers = this.cachedDrawPages.get(hash);
            // 修正乱序到达时的首帧，后续动画仍由引擎逐元素合成。
            if (layers && reordered.delete(layers) && this.offscreenCanvas) {
                this.slideCache.invalidate(hash);
                this.composeLayers(hash);
            }
            return finish.call(this);
        };
    }

    const controls = window.mioControls = {
        play() {
            const m = app.map;
            if (saved || !m.slideShowPresenter) return;
            installLayerOrder();
            const rect = app.activeDocument.activeLayout.viewedRectangle;
            saved = {part:m.getCurrentPartNumber(), x:rect.pX1, y:rect.pY1, time:Date.now()};
            // 始终在当前画布启动，避免演讲者控制台或独立窗口接管。
            m.fire("newfullscreen", {startSlideNumber:saved.part});
        },
        status() {
            const p = app.map.slideShowPresenter, nav = p?._slideShowNavigator;
            const canvas = document.getElementById("slideshow-canvas");
            const stage = document.getElementById("presenter-container");
            if (stage && canvas && saved) {
                if (stage.parentElement !== document.body) document.body.appendChild(stage);
                document.body.classList.add("mio-playing");
                if (nav?.isEnabled && p._metaPresentation && canvas.width && canvas.height &&
                    canvas.clientWidth && canvas.clientHeight) {
                    saved.started = true;
                    return true;
                }
            }
            if (saved && ((!stage && saved.started) || (!saved.started && Date.now()-saved.time > 15000))) {
                controls.stop();
            }
            return false;
        },
        stop() {
            const old = saved;
            saved = null;
            try {
                if (document.getElementById("presenter-container")) app.map.slideShowPresenter.endPresentation(true);
            } finally {
                document.body.classList.remove("mio-playing");
                if (document.fullscreenElement?.id === "presenter-container") document.exitFullscreen();
                if (old) requestAnimationFrame(() => {
                    app.map.setPart(old.part);
                    app.activeDocument.activeLayout.scrollTo(old.x,old.y);
                });
            }
        },
        select(type,x,y,count) {
            const mc = app.activeDocument.mouseControl;
            const anchor = app.sectionContainer.getDocumentAnchor();
            const box = app.sectionContainer.getCanvasBoundingClientRect();
            const point = mc.currentPosition.clone();
            point.pX = (x*innerWidth-box.left)*app.dpiScale-anchor[0];
            point.pY = (y*innerHeight-box.top)*app.dpiScale-anchor[1];
            mc.refreshPosition(point);
            mc.postCoreMouseEvent(type,mc.currentPosition,count,1,0);
            controls.markers();
        },
        markers() {
            for (const id of ["cell_selection_handle_start","cell_selection_handle_end",
                              "selection_start_handle","selection_end_handle"]) {
                const marker = app.sectionContainer.getSectionWithName(id);
                if (!marker || marker.mio) continue;
                marker.mio = true;
                marker.onDraw = function() {
                    const side = 4*app.dpiScale;
                    this.context.save();
                    this.context.fillStyle = "#41668e";
                    this.context.fillRect((this.size[0]-side)/2,(this.size[1]-side)/2,side,side);
                    this.context.restore();
                };
            }
        },
        copy() {
            const map = app.map;
            if (request || !map._clip || map.wopi?.DisableCopy) return;
            text = null;
            const receive = event => {
                if (event.msgId !== "Action_Copy_Resp") return;
                text = event.args?.content ?? "";
                finish();
            };
            function finish() {
                map.off("postMessage",receive);
                map._clip.setActionCopy(false);
                clearTimeout(request);
                request = null;
            }
            request = setTimeout(finish,1800);
            map.on("postMessage",receive);
            map._clip.setActionCopy(true);
            app.socket.sendMessage("gettextselection mimetype=text/plain;charset=utf-8");
        },
        take() {
            const result = text;
            text = null;
            return result;
        }
    };
})();
