// Compiles and links GLSL program pairs on the real GPU driver (EGL device platform, no window).
// usage: linkcheck VS FS [VS FS ...]   prints "ok" or the driver's log per pair; exit 1 on any failure.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GL/gl.h>
#include <GL/glext.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static char *slurp(const char *path) {
    FILE *f = fopen(path, "rb"); if (!f) { perror(path); exit(2); }
    fseek(f, 0, SEEK_END); long n = ftell(f); rewind(f);
    char *s = malloc(n + 1); fread(s, 1, n, f); s[n] = 0; fclose(f); return s;
}
#define P(t, n) t n = (t) eglGetProcAddress(#n)
int main(int argc, char **argv) {
    P(PFNEGLQUERYDEVICESEXTPROC, eglQueryDevicesEXT);
    P(PFNEGLGETPLATFORMDISPLAYEXTPROC, eglGetPlatformDisplayEXT);
    EGLDeviceEXT dev[8]; EGLint nd = 0; eglQueryDevicesEXT(8, dev, &nd);
    EGLDisplay d = eglGetPlatformDisplayEXT(EGL_PLATFORM_DEVICE_EXT, dev[0], NULL);
    eglInitialize(d, NULL, NULL); eglBindAPI(EGL_OPENGL_API);
    EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT, EGL_NONE}; EGLConfig c; EGLint nc;
    eglChooseConfig(d, ca, &c, 1, &nc);
    EGLint xa[] = {EGL_CONTEXT_MAJOR_VERSION, 4, EGL_CONTEXT_MINOR_VERSION, 5, EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_COMPATIBILITY_PROFILE_BIT, EGL_NONE};
    EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa); eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, x);
    P(PFNGLCREATESHADERPROC, glCreateShader); P(PFNGLSHADERSOURCEPROC, glShaderSource); P(PFNGLCOMPILESHADERPROC, glCompileShader);
    P(PFNGLGETSHADERIVPROC, glGetShaderiv); P(PFNGLGETSHADERINFOLOGPROC, glGetShaderInfoLog); P(PFNGLCREATEPROGRAMPROC, glCreateProgram);
    P(PFNGLATTACHSHADERPROC, glAttachShader); P(PFNGLLINKPROGRAMPROC, glLinkProgram); P(PFNGLGETPROGRAMIVPROC, glGetProgramiv);
    P(PFNGLGETPROGRAMINFOLOGPROC, glGetProgramInfoLog);
    if (!strstr((const char *) glGetString(GL_RENDERER), "NVIDIA") && !getenv("LINKCHECK_ANY")) {
        fprintf(stderr, "not the NVIDIA driver: %s\n", glGetString(GL_RENDERER)); return 2;
    }
    int bad = 0; static char log[65536];
    for (int i = 1; i + 1 < argc; i += 2) {
        GLuint p = glCreateProgram(); int failed = 0;
        for (int k = 0; k < 2; k++) {
            GLuint s = glCreateShader(k ? GL_FRAGMENT_SHADER : GL_VERTEX_SHADER); const char *src = slurp(argv[i + k]);
            glShaderSource(s, 1, &src, NULL); glCompileShader(s); GLint ok; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
            if (!ok) { glGetShaderInfoLog(s, sizeof log, NULL, log); printf("%s: compile failed\n%s\n", argv[i + k], log); failed = 1; }
            glAttachShader(p, s);
        }
        if (!failed) {
            glLinkProgram(p); GLint ok; glGetProgramiv(p, GL_LINK_STATUS, &ok);
            if (!ok) { glGetProgramInfoLog(p, sizeof log, NULL, log); printf("%s + %s: link failed\n%s\n", argv[i], argv[i + 1], log); failed = 1; }
        }
        if (!failed) printf("ok %s\n", argv[i]);
        bad |= failed;
    }
    return bad;
}
