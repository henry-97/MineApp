/*
 * 最小 TLS 客户端（底座：裁剪版 wolfSSL），服务 adb 的两条链路：
 *
 *   ① 配对：TCP → 直接 TLS（不用 STLS）
 *   ② 连接：TCP → 明文 CNXN → 对端回 STLS → 回 STLS → 同一 socket 上 TLS
 *
 * ②的顺序是踩了很久才发现的：adbd 的无线调试端口不是一上来就 TLS，
 * 先要在明文里完成一次 STLS 协商，再升级。
 */
#include <jni.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <arpa/inet.h>
#include <sys/time.h>
#include <sys/ioctl.h>
#include <android/log.h>

#include <wolfssl/options.h>
#include <wolfssl/ssl.h>

#define TAG "PAIRTLS"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static int inited;

static void ensure_init(void) {
    if (!inited) { wolfSSL_Init(); inited = 1; }
}

static int read_full(int fd, unsigned char *buf, int n) {
    int got = 0;
    while (got < n) {
        int r = (int) recv(fd, buf + got, n - got, 0);
        if (r <= 0) return 0;
        got += r;
    }
    return 1;
}

static int write_full(int fd, const unsigned char *buf, int n) {
    int sent = 0;
    while (sent < n) {
        int r = (int) send(fd, buf + sent, n - sent, 0);
        if (r <= 0) return 0;
        sent += r;
    }
    return 1;
}

static int tcp_connect(const char *host, int port) {
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return -1;
    struct sockaddr_in a;
    memset(&a, 0, sizeof(a));
    a.sin_family = AF_INET;
    a.sin_port = htons((uint16_t) port);
    if (inet_pton(AF_INET, host, &a.sin_addr) != 1) { close(fd); return -1; }
    if (connect(fd, (struct sockaddr *) &a, sizeof(a)) != 0) { close(fd); return -1; }
    int nodelay = 1;
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &nodelay, sizeof(nodelay));
    // 读超时：没有它一旦对端不说话，整个线程会永久卡住
    struct timeval tv;
    tv.tv_sec = 8;
    tv.tv_usec = 0;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    return fd;
}

/** 建 TLS 上下文并握手；失败返回 NULL */
static WOLFSSL *do_handshake(JNIEnv *env, int fd, jbyteArray jCert, jbyteArray jKey,
                             int keep_arrays) {
    ensure_init();
    // 只保留 TLS1.3：实测 adbd 直接拒绝 1.2，留两套等于白背一份握手与 PRF 代码
    WOLFSSL_CTX *ctx = wolfSSL_CTX_new(wolfTLSv1_3_client_method());
    if (!ctx) { LOGE("CTX 创建失败"); return NULL; }

    if (jCert != NULL && jKey != NULL) {
        jsize cn = (*env)->GetArrayLength(env, jCert);
        jsize kn = (*env)->GetArrayLength(env, jKey);
        jbyte *cb = (*env)->GetByteArrayElements(env, jCert, NULL);
        jbyte *kb = (*env)->GetByteArrayElements(env, jKey, NULL);
        int rc1 = wolfSSL_CTX_use_certificate_buffer(ctx, (const unsigned char *) cb, cn,
                                                     WOLFSSL_FILETYPE_ASN1);
        int rc2 = wolfSSL_CTX_use_PrivateKey_buffer(ctx, (const unsigned char *) kb, kn,
                                                    WOLFSSL_FILETYPE_ASN1);
        (*env)->ReleaseByteArrayElements(env, jCert, cb, JNI_ABORT);
        (*env)->ReleaseByteArrayElements(env, jKey, kb, JNI_ABORT);
        if (rc1 != WOLFSSL_SUCCESS || rc2 != WOLFSSL_SUCCESS) {
            LOGE("加载证书/私钥失败 cert=%d key=%d", rc1, rc2);
            wolfSSL_CTX_free(ctx);
            return NULL;
        }
    } else {
        LOGE("没有客户端证书，adbd 会直接断开");
    }

    wolfSSL_CTX_set_verify(ctx, SSL_VERIFY_NONE, NULL);

    WOLFSSL *ssl = wolfSSL_new(ctx);
    if (!ssl) { wolfSSL_CTX_free(ctx); return NULL; }
    wolfSSL_set_fd(ssl, fd);
    // 只有配对路径需要 exporter（channel binding）；连接路径不需要，
    // 保留 arrays 可能影响 TLS1.3 握手后的读，所以按需开启。
    if (keep_arrays) wolfSSL_KeepArrays(ssl);

    if (wolfSSL_connect(ssl) != WOLFSSL_SUCCESS) {
        int e = wolfSSL_get_error(ssl, 0);
        LOGE("握手失败 (err=%d, %s)", e, wolfSSL_ERR_reason_error_string(e));
        wolfSSL_free(ssl);
        wolfSSL_CTX_free(ctx);
        return NULL;
    }
    LOGI("TLS 握手完成: %s", wolfSSL_get_cipher(ssl));
    return ssl;
}

/** 明文 CNXN → 收 STLS → 回 STLS */
static int stls_upgrade(int fd, const unsigned char *hello, int helloLen) {
    if (!write_full(fd, hello, helloLen)) { LOGE("发 CNXN 失败"); return 0; }
    unsigned char head[24];
    if (!read_full(fd, head, 24)) { LOGE("读 STLS 请求失败"); return 0; }

    unsigned int cmd = (unsigned int) head[0] | ((unsigned int) head[1] << 8) |
                       ((unsigned int) head[2] << 16) | ((unsigned int) head[3] << 24);
    if (cmd != 0x534c5453u) { LOGE("对端未要求 TLS cmd=%08x", cmd); return 0; }

    unsigned char ack[24];
    memset(ack, 0, sizeof(ack));
    memcpy(ack, head, 12);
    unsigned int magic = 0x534c5453u ^ 0xffffffffu;
    ack[20] = (unsigned char) (magic & 0xff);
    ack[21] = (unsigned char) ((magic >> 8) & 0xff);
    ack[22] = (unsigned char) ((magic >> 16) & 0xff);
    ack[23] = (unsigned char) ((magic >> 24) & 0xff);
    if (!write_full(fd, ack, 24)) { LOGE("发 STLS 应答失败"); return 0; }
    LOGI("STLS 协商完成");
    return 1;
}

/** 配对路径：TCP + 直接 TLS（不带 STLS），返回 ssl 句柄 */
JNIEXPORT jlong JNICALL
Java_com_henry_appmanager_PairTls_nConnect(JNIEnv *env, jclass c, jstring jhost, jint port,
                                         jbyteArray jCert, jbyteArray jKey) {
    const char *host = (*env)->GetStringUTFChars(env, jhost, NULL);
    int fd = tcp_connect(host, port);
    (*env)->ReleaseStringUTFChars(env, jhost, host);
    if (fd < 0) { LOGE("TCP 连接失败"); return 0; }
    WOLFSSL *ssl = do_handshake(env, fd, jCert, jKey, 1);
    return (jlong) (intptr_t) ssl;
}

/** 连接路径：TCP → STLS 升级 → TLS，返回 ssl 句柄 */
JNIEXPORT jlong JNICALL
Java_com_henry_appmanager_PairTls_nConnectTls(JNIEnv *env, jclass c, jstring jhost, jint port,
                                            jbyteArray jHello, jbyteArray jCert, jbyteArray jKey) {
    const char *host = (*env)->GetStringUTFChars(env, jhost, NULL);
    int fd = tcp_connect(host, port);
    (*env)->ReleaseStringUTFChars(env, jhost, host);
    if (fd < 0) { LOGE("TCP 连接失败"); return 0; }

    jsize hn = (*env)->GetArrayLength(env, jHello);
    jbyte *hb = (*env)->GetByteArrayElements(env, jHello, NULL);
    int ok = stls_upgrade(fd, (const unsigned char *) hb, hn);
    (*env)->ReleaseByteArrayElements(env, jHello, hb, JNI_ABORT);
    if (!ok) return 0;

    WOLFSSL *ssl = do_handshake(env, fd, jCert, jKey, 0);   // 连接路径不保留 arrays
    return (jlong) (intptr_t) ssl;
}

JNIEXPORT jbyteArray JNICALL
Java_com_henry_appmanager_PairTls_nExportKeyingMaterial(JNIEnv *env, jclass c, jlong sslPtr, jint len) {
    WOLFSSL *ssl = (WOLFSSL *) (intptr_t) sslPtr;
    if (!ssl || len <= 0 || len > 128) return NULL;

    // 标签含结尾 NUL，共 10 字节（C 的 sizeof）——少一个 0x00 就派生出不同的密钥
    static const char LABEL[] = "adb-label\0\0";
    unsigned char out[128];
    int r = wolfSSL_export_keying_material(ssl, out, (size_t) len, LABEL, 10, NULL, 0, 0);
    if (r != WOLFSSL_SUCCESS) { LOGE("导出密钥材料失败 ret=%d", r); return NULL; }

    jbyteArray res = (*env)->NewByteArray(env, len);
    (*env)->SetByteArrayRegion(env, res, 0, len, (const jbyte *) out);
    return res;
}

JNIEXPORT jint JNICALL
Java_com_henry_appmanager_PairTls_nWrite(JNIEnv *env, jclass c, jlong sslPtr, jbyteArray data) {
    WOLFSSL *ssl = (WOLFSSL *) (intptr_t) sslPtr;
    if (!ssl) return -1;
    jsize n = (*env)->GetArrayLength(env, data);
    jbyte *b = (*env)->GetByteArrayElements(env, data, NULL);
    int total = 0;
    while (total < n) {
        int w = wolfSSL_write(ssl, b + total, n - total);
        if (w <= 0) {
            int e = wolfSSL_get_error(ssl, w);
            LOGE("写失败 %d/%d err=%d", total, (int) n, e);
            (*env)->ReleaseByteArrayElements(env, data, b, JNI_ABORT);
            return -1;
        }
        total += w;
    }
    (*env)->ReleaseByteArrayElements(env, data, b, JNI_ABORT);
    return total;
}

JNIEXPORT jint JNICALL
Java_com_henry_appmanager_PairTls_nRead(JNIEnv *env, jclass c, jlong sslPtr, jbyteArray buf,
                                      jint off, jint len) {
    WOLFSSL *ssl = (WOLFSSL *) (intptr_t) sslPtr;
    if (!ssl) return -1;
    unsigned char tmp[4096];
    if (len > (int) sizeof(tmp)) len = sizeof(tmp);
    int r = wolfSSL_read(ssl, tmp, len);
    if (r <= 0) {
        // 排障：区分「对端没发」与「TLS 层解不出来」
        int e = wolfSSL_get_error(ssl, r);
        int avail = -1;
        int fd = wolfSSL_get_fd(ssl);
        if (fd >= 0) ioctl(fd, FIONREAD, &avail);
        LOGE("wolfSSL_read r=%d err=%d pending=%d fd=%d avail=%d", r, e,
             wolfSSL_pending(ssl), fd, avail);
        return r;
    }
    (*env)->SetByteArrayRegion(env, buf, off, r, (const jbyte *) tmp);
    return r;
}

JNIEXPORT void JNICALL
Java_com_henry_appmanager_PairTls_nClose(JNIEnv *env, jclass c, jlong sslPtr) {
    WOLFSSL *ssl = (WOLFSSL *) (intptr_t) sslPtr;
    if (!ssl) return;
    WOLFSSL_CTX *ctx = wolfSSL_get_SSL_CTX(ssl);
    wolfSSL_shutdown(ssl);
    wolfSSL_free(ssl);
    if (ctx) wolfSSL_CTX_free(ctx);
}
