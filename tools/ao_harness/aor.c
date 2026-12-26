// Renders ship AO with the real vsao shader blocks through the real GL pipeline.
// aor vs.glsl fs.glsl occ.bin nOccVoxels mesh.bin W H out.f32
// mesh.bin: float viewProj[16]; int renderOrigin[3]; int nGroups; per group {int self; int nVerts; float v[nVerts*6]}
#define GL_GLEXT_PROTOTYPES
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GL/glcorearb.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static char *slurp(const char *p, long *len) {
    FILE *f = fopen(p, "rb"); if (!f) { perror(p); exit(2); }
    fseek(f, 0, SEEK_END); long n = ftell(f); rewind(f);
    char *b = malloc(n + 1); if (fread(b, 1, n, f) != (size_t) n && n) exit(3); b[n] = 0; fclose(f); if (len) *len = n; return b;
}
static GLuint shader(GLenum t, const char *path) {
    const char *src = slurp(path, NULL);
    GLuint s = glCreateShader(t); glShaderSource(s, 1, &src, NULL); glCompileShader(s);
    GLint ok; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char log[16384]; glGetShaderInfoLog(s, sizeof log, NULL, log); printf("COMPILE FAIL %s:\n%s\n", path, log); exit(1); }
    return s;
}
int main(int argc, char **argv) {
    if (argc != 9) { puts("bad args"); return 2; }
    // The device platform reaches the NVIDIA driver; the default display can fall back to Mesa or fail.
    PFNEGLQUERYDEVICESEXTPROC qd = (void *) eglGetProcAddress("eglQueryDevicesEXT");
    PFNEGLGETPLATFORMDISPLAYEXTPROC gpd = (void *) eglGetProcAddress("eglGetPlatformDisplayEXT");
    EGLDeviceEXT devs[8]; EGLint nd = 0; EGLDisplay d = EGL_NO_DISPLAY;
    if (qd && gpd && qd(8, devs, &nd) && nd > 0) d = gpd(EGL_PLATFORM_DEVICE_EXT, devs[0], NULL);
    if (d == EGL_NO_DISPLAY) d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    eglInitialize(d, NULL, NULL);
    EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT, EGL_NONE};
    EGLConfig c; EGLint nc; eglChooseConfig(d, ca, &c, 1, &nc); eglBindAPI(EGL_OPENGL_API);
    EGLint xa[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 3,
                   EGL_CONTEXT_OPENGL_PROFILE_MASK, EGL_CONTEXT_OPENGL_CORE_PROFILE_BIT, EGL_NONE};
    EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa);
    if (!eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, x)) { puts("no context"); return 2; }

    GLuint p = glCreateProgram();
    glAttachShader(p, shader(GL_VERTEX_SHADER, argv[1])); glAttachShader(p, shader(GL_FRAGMENT_SHADER, argv[2]));
    glBindAttribLocation(p, 0, "a_Pos"); glBindAttribLocation(p, 1, "a_Normal");
    glBindFragDataLocation(p, 0, "o_Out");
    glLinkProgram(p);
    GLint ok; glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) { char log[16384]; glGetProgramInfoLog(p, sizeof log, NULL, log); printf("LINK FAIL:\n%s\n", log); return 1; }
    glUseProgram(p);
    // AOR_DUMPBIN=path: writes the linked program binary (NVIDIA's carries the compiled assembly as text).
    if (getenv("AOR_DUMPBIN")) {
        GLint len = 0; glGetProgramiv(p, GL_PROGRAM_BINARY_LENGTH, &len);
        void *bin = malloc(len); GLenum fmt; glGetProgramBinary(p, len, NULL, &fmt, bin);
        FILE *bf = fopen(getenv("AOR_DUMPBIN"), "wb"); fwrite(bin, 1, len, bf); fclose(bf);
    }

    long occBytes; float *occ = (float *) slurp(argv[3], &occBytes);
    GLuint tb; glGenBuffers(1, &tb); glBindBuffer(GL_TEXTURE_BUFFER, tb);
    glBufferData(GL_TEXTURE_BUFFER, occBytes > 0 ? occBytes : 32, occ, GL_STATIC_DRAW);
    GLuint tex; glGenTextures(1, &tex); glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_BUFFER, tex);
    glTexBuffer(GL_TEXTURE_BUFFER, GL_RGBA32F, tb);
    glUniform1i(glGetUniformLocation(p, "u_VsShipOccluders"), 3);
    glUniform1i(glGetUniformLocation(p, "u_VsShipOccluderCount"), atoi(argv[4]));

    long mBytes; char *m = slurp(argv[5], &mBytes);
    float *vp = (float *) m; int *ro = (int *) (m + 64); int nG = *(int *) (m + 76);
    glUniformMatrix4fv(glGetUniformLocation(p, "u_ViewProj"), 1, GL_FALSE, vp);
    glUniform3i(glGetUniformLocation(p, "u_VsRenderOrigin"), ro[0], ro[1], ro[2]);
    GLint selfLoc = glGetUniformLocation(p, "u_VsSelfShipIndex");

    int W = atoi(argv[6]), H = atoi(argv[7]);
    GLuint fbo, col, dep; glGenFramebuffers(1, &fbo); glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glGenTextures(1, &col); glBindTexture(GL_TEXTURE_2D, col);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, W, H, 0, GL_RGBA, GL_FLOAT, NULL);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, col, 0);
    glGenRenderbuffers(1, &dep); glBindRenderbuffer(GL_RENDERBUFFER, dep);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT32F, W, H);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, dep);
    glViewport(0, 0, W, H); glEnable(GL_DEPTH_TEST);
    glClearColor(-1, -1, -1, -1); glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

    GLuint vao; glGenVertexArrays(1, &vao); glBindVertexArray(vao);
    char *cur = m + 80;
    GLuint *vbs = malloc(sizeof(GLuint) * (nG > 0 ? nG : 1));
    int *selfs = malloc(sizeof(int) * (nG > 0 ? nG : 1)), *counts = malloc(sizeof(int) * (nG > 0 ? nG : 1));
    for (int g = 0; g < nG; g++) {
        selfs[g] = ((int *) cur)[0]; counts[g] = ((int *) cur)[1]; cur += 8;
        glGenBuffers(1, &vbs[g]); glBindBuffer(GL_ARRAY_BUFFER, vbs[g]);
        glBufferData(GL_ARRAY_BUFFER, (long) counts[g] * 24, cur, GL_STATIC_DRAW); cur += (long) counts[g] * 24;
    }
    // AOR_BENCH=n: draws the scene n more times under GPU timer queries and prints the median, in ms.
    int reps = getenv("AOR_BENCH") ? atoi(getenv("AOR_BENCH")) : 0;
    double *ms = malloc(sizeof(double) * (reps > 0 ? reps : 1));
    GLuint query; glGenQueries(1, &query);
    for (int k = -1; k < reps; k++) {
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        if (k >= 0) glBeginQuery(GL_TIME_ELAPSED, query);
        for (int g = 0; g < nG; g++) {
            glBindBuffer(GL_ARRAY_BUFFER, vbs[g]);
            glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 24, (void *) 0); glEnableVertexAttribArray(0);
            glVertexAttribPointer(1, 3, GL_FLOAT, GL_FALSE, 24, (void *) 12); glEnableVertexAttribArray(1);
            glUniform1i(selfLoc, selfs[g]);
            glDrawArrays(GL_TRIANGLES, 0, counts[g]);
        }
        if (k >= 0) {
            glEndQuery(GL_TIME_ELAPSED);
            GLuint64 ns; glGetQueryObjectui64v(query, GL_QUERY_RESULT, &ns); ms[k] = ns / 1e6;
        }
    }
    if (reps > 0) {
        for (int i = 1; i < reps; i++) for (int j = i; j > 0 && ms[j] < ms[j - 1]; j--) { double t = ms[j]; ms[j] = ms[j - 1]; ms[j - 1] = t; }
        printf("BENCH median %.3f ms  min %.3f  max %.3f\n", ms[reps / 2], ms[0], ms[reps - 1]);
    }
    float *out = malloc((size_t) W * H * 16);
    glReadPixels(0, 0, W, H, GL_RGBA, GL_FLOAT, out);
    FILE *f = fopen(argv[8], "wb"); fwrite(out, 16, (size_t) W * H, f); fclose(f);
    GLenum e = glGetError(); if (e) { printf("GL error 0x%x\n", e); return 1; }
    return 0;
}
