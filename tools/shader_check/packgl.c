// The GL side of packs.py: one context on the real driver (EGL device platform, no window), told what to do on stdin.
//   link <type path>...              compiles and links the stages (v c e g f)
//   run <path> <vertices> <name>...  runs a vertex shader by itself and prints those outputs of every vertex
// Answers "ok", or "ok <n>" and n floats, or "bad <bytes>" and the driver's log.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#define GL_GLEXT_PROTOTYPES
#include <GL/gl.h>
#include <GL/glext.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static char *slurp(const char *path) {
    FILE *f = fopen(path, "rb"); if (!f) { perror(path); exit(2); }
    fseek(f, 0, SEEK_END); long n = ftell(f); rewind(f);
    char *s = malloc(n + 1); if (fread(s, 1, n, f) != (size_t) n) exit(2);
    s[n] = 0; fclose(f); return s;
}
static char text[1 << 20];
static int bad(void) { printf("bad %zu\n%s\n", strlen(text), text); return 0; }
static GLuint shader(GLenum type, const char *path) {
    GLuint s = glCreateShader(type); char *src = slurp(path); const char *c = src;
    glShaderSource(s, 1, &c, NULL); glCompileShader(s); free(src);
    GLint ok; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (ok) return s;
    snprintf(text, 256, "%s: ", path); glGetShaderInfoLog(s, sizeof text - 256, NULL, text + strlen(text)); glDeleteShader(s); return 0;
}
static int linked(GLuint p) {
    glLinkProgram(p); GLint ok; glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) glGetProgramInfoLog(p, sizeof text, NULL, text);
    return ok;
}
int main(void) {
    PFNEGLQUERYDEVICESEXTPROC query = (PFNEGLQUERYDEVICESEXTPROC) eglGetProcAddress("eglQueryDevicesEXT");
    PFNEGLGETPLATFORMDISPLAYEXTPROC display = (PFNEGLGETPLATFORMDISPLAYEXTPROC) eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDeviceEXT dev[8]; EGLint nd = 0; query(8, dev, &nd);
    EGLDisplay d = display(EGL_PLATFORM_DEVICE_EXT, dev[0], NULL);
    eglInitialize(d, NULL, NULL); eglBindAPI(EGL_OPENGL_API);
    EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT, EGL_NONE}; EGLConfig c; EGLint nc;
    eglChooseConfig(d, ca, &c, 1, &nc);
    // As the game's.
    EGLint xa[] = {EGL_CONTEXT_MAJOR_VERSION, 4, EGL_CONTEXT_MINOR_VERSION, 6, EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT, EGL_NONE};
    eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, eglCreateContext(d, c, EGL_NO_CONTEXT, xa));
    if (!strstr((const char *) glGetString(GL_RENDERER), "NVIDIA") && !getenv("LINKCHECK_ANY")) {
        fprintf(stderr, "not the NVIDIA driver: %s\n", glGetString(GL_RENDERER)); return 2;
    }
    // A draw needs a whole framebuffer, even one that draws nothing.
    GLuint fbo, rb; glGenFramebuffers(1, &fbo); glBindFramebuffer(GL_FRAMEBUFFER, fbo); glGenRenderbuffers(1, &rb); glBindRenderbuffer(GL_RENDERBUFFER, rb);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, 4, 4); glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, rb);
    static char line[65536];
    while (fgets(line, sizeof line, stdin)) {
        char *word = strtok(line, " \n"); if (!word) continue;
        GLuint p = glCreateProgram(); int ok = 1;
        if (!strcmp(word, "link")) {
            for (char *t; ok && (t = strtok(NULL, " \n"));) {
                GLenum type = *t == 'v' ? GL_VERTEX_SHADER : *t == 'c' ? GL_TESS_CONTROL_SHADER : *t == 'e' ? GL_TESS_EVALUATION_SHADER
                    : *t == 'g' ? GL_GEOMETRY_SHADER : GL_FRAGMENT_SHADER;
                GLuint s = shader(type, strtok(NULL, " \n"));
                if (s) { glAttachShader(p, s); glDeleteShader(s); } else ok = 0;
            }
            if (ok && linked(p)) printf("ok\n"); else bad();
        } else {
            GLuint s = shader(GL_VERTEX_SHADER, strtok(NULL, " \n")); int n = atoi(strtok(NULL, " \n"));
            const char *names[256]; int k = 0;
            while ((names[k] = strtok(NULL, " \n"))) k++;
            if (s) { glAttachShader(p, s); glDeleteShader(s); glTransformFeedbackVaryings(p, k, names, GL_INTERLEAVED_ATTRIBS); }
            if (!s || !linked(p)) bad();
            else {
                int floats = 0;
                for (int i = 0; i < k; i++) { char nm[256]; GLsizei l, size; GLenum type; glGetTransformFeedbackVarying(p, i, 256, &l, &size, &type, nm);
                    floats += size * (type == GL_FLOAT ? 1 : type == GL_FLOAT_VEC2 ? 2 : type == GL_FLOAT_VEC3 ? 3 : 4); }
                GLuint vao, buf; glGenVertexArrays(1, &vao); glBindVertexArray(vao); glGenBuffers(1, &buf);
                glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER, 0, buf);
                glBufferData(GL_TRANSFORM_FEEDBACK_BUFFER, 4L * floats * n, NULL, GL_STREAM_READ);
                glUseProgram(p); glEnable(GL_RASTERIZER_DISCARD); glBeginTransformFeedback(GL_POINTS); glDrawArrays(GL_POINTS, 0, n);
                glEndTransformFeedback(); glDisable(GL_RASTERIZER_DISCARD);
                float *v = malloc(4L * floats * n); glGetBufferSubData(GL_TRANSFORM_FEEDBACK_BUFFER, 0, 4L * floats * n, v);
                printf("ok %d\n", floats * n);
                for (int i = 0; i < floats * n; i++) printf("%.9g ", v[i]);
                printf("\n"); free(v); glUseProgram(0); glDeleteBuffers(1, &buf); glDeleteVertexArrays(1, &vao);
                GLenum e = glGetError(); if (e) fprintf(stderr, "GL error 0x%x\n", e);
            }
        }
        glDeleteProgram(p); fflush(stdout);
    }
    return 0;
}
