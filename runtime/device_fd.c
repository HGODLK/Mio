// 仅在用户选定设备的子进程中加载，使用 Android 授权后传入的文件描述符。
// 客户端为 64 位 Ubuntu，使用其 libc 动态符号，不链接 Android libc。
extern void *dlsym(void *, const char *);
extern char *getenv(const char *);
extern int atoi(const char *), strcmp(const char *,const char *), dup(int);
extern void *calloc(unsigned long, unsigned long);
#define NEXT(name) dlsym((void *)-1, #name)
static int fd(void) { return atoi(getenv("DESK_USB_FD")); }
static const char *bus = "/dev/bus/usb";
void *opendir(const char *path) {
    void *(*real)(const char *) = NEXT(opendir);
    if (!strcmp(path, bus)) path = getenv("DESK_USB_BUS");
    else if (!strcmp(path, "/dev/bus/usb/001")) path = getenv("DESK_USB_DIR");
    return real(path);
}
#define OPEN(name) int name(const char *path,int flags, unsigned mode) { \
    if (!strcmp(path,"/dev/bus/usb/001/001")) return dup(fd()); \
    int (*real)(const char *,int,unsigned) = NEXT(name); \
    return real(path, flags, mode); \
}
OPEN(open)
OPEN(open64)

// 动态链接的 libusb 客户端仅看到本次选中的一个设备。
static void *handle, *device;
int libusb_init(void **ctx) {
    int (*set)(void *, int, ...) = NEXT(libusb_set_option);
    int (*init)(void **) = NEXT(libusb_init);
    if (set) set(0, 2);
    return init(ctx);
}
long libusb_get_device_list(void *ctx, void ***out) {
    int (*wrap)(void *, long, void **) = NEXT(libusb_wrap_sys_device);
    void *(*get)(void *) = NEXT(libusb_get_device);
    void *(*ref)(void *) = NEXT(libusb_ref_device);
    if (!wrap || !get || !ref) return -12;
    if (!handle) {
        int result = wrap(ctx, fd(), &handle);
        if (result) return result;
        device = get(handle);
    }
    *out = calloc(2, sizeof(void *));
    if (!*out) return -11;
    (*out)[0] = ref(device);
    return 1;
}
int libusb_open(void *dev, void **out) {
    if (dev && dev == device) { *out = handle; return 0; }
    int (*real)(void *, void **) = NEXT(libusb_open);
    return real(dev, out);
}
void libusb_close(void *h) {
    void (*real)(void *) = NEXT(libusb_close);
    if (h != handle) real(h);
}
void libusb_exit(void *ctx) {
    void (*real)(void *) = NEXT(libusb_exit);
    void (*close)(void *) = NEXT(libusb_close);
    if (handle) { close(handle); handle = device = 0; }
    real(ctx);
}
