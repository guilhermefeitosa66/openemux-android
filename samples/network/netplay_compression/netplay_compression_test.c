/* Netplay savestate compression between the Android engine and a stock
 * desktop RetroArch (OpenEmux issue 1341).
 *
 * The Android engine is built without HAVE_ZLIB.  It used to advertise no
 * compression in the handshake, which put both peers on the pipe backend,
 * and stock RetroArch's pipe_trans() writes through the NULL err netplay
 * passes it: the desktop crashed on every game with a phone.  The engine
 * now advertises NETPLAY_COMPRESSION_ZLIB, served by the built-in DEFLATE
 * codec, so this checks:
 *
 *  1. the value netplay_private.h advertises includes zlib, in a build
 *     without HAVE_ZLIB, and a stock peer offering zlib negotiates zlib;
 *  2. without HAVE_ZLIB, trans_stream_get_zlib_*_backend() is the built-in
 *     codec (so 3 and 4 exercise what the engine runs);
 *  3. a savestate the engine compresses, the way netplay_send_savestate()
 *     does, is inflated by stock RetroArch's zlib backend to the same bytes;
 *  4. a savestate stock RetroArch compresses is loaded by the engine with
 *     the exact checks of the NETPLAY_CMD_LOAD_SAVESTATE handler;
 *  5. both hold over several states on the same streams, as a session
 *     reuses them for every resync;
 *  6. two engines still agree with each other (Android to Android).
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <time.h>

#include <boolean.h>
#include <streams/trans_stream.h>

#include "compression_fragment.h"

/* stock RetroArch's zlib backend, from trans_stream_zlib.c */
extern const struct trans_stream_backend zlib_deflate_backend;
extern const struct trans_stream_backend zlib_inflate_backend;

static unsigned failures = 0;
static unsigned checks   = 0;
#define CHECK(cond, ...) do { checks++; if (!(cond)) { printf("      FAIL: "); printf(__VA_ARGS__); printf("\n"); failures++; } } while (0)

/* A savestate-shaped buffer: zero pages, structured pages, noisy pages,
 * varied by seed. */
static void fill_state(uint8_t *b, size_t n, uint32_t seed)
{
   uint32_t x = 0x9E3779B9u ^ seed;
   size_t i, j;
   for (i = 0; i < n; i += 4096)
   {
      unsigned kind;
      x    = x * 1664525u + 1013904223u;
      kind = (x >> 24) % 3;
      for (j = i; j < n && j < i + 4096; j++)
      {
         if (kind == 0)
            b[j] = 0;
         else if (kind == 1)
            b[j] = (uint8_t)((j * 7) ^ (j >> 5));
         else
         {
            x    = x * 1664525u + 1013904223u;
            b[j] = (uint8_t)(x >> 24);
         }
      }
   }
}

struct peer
{
   const char *name;
   const struct trans_stream_backend *deflate;
   const struct trans_stream_backend *inflate;
   void *deflate_stream;
   void *inflate_stream;
};

static void peer_init(struct peer *p, const char *name,
      const struct trans_stream_backend *deflate)
{
   p->name           = name;
   p->deflate        = deflate;
   /* select_compression(): the decompressor is the compressor's reverse */
   p->inflate        = deflate->reverse;
   p->deflate_stream = p->deflate->stream_new();
   p->inflate_stream = p->inflate->stream_new();
}

static void peer_free(struct peer *p)
{
   p->deflate->stream_free(p->deflate_stream);
   p->inflate->stream_free(p->inflate_stream);
}

/* netplay_send_savestate(): one flushed trans() into a buffer twice the
 * state's size, err == NULL.  Returns the compressed size, 0 on failure. */
static uint32_t send_state(struct peer *p, const uint8_t *state,
      uint32_t size, uint8_t *zbuffer, uint32_t zbuffer_size)
{
   uint32_t rd = 0, wn = 0;
   p->deflate->set_in(p->deflate_stream, state, size);
   p->deflate->set_out(p->deflate_stream, zbuffer, zbuffer_size);
   if (!p->deflate->trans(p->deflate_stream, true, &rd, &wn, NULL))
      return 0;
   if (rd != size)
      return 0;
   return wn;
}

/* The NETPLAY_CMD_LOAD_SAVESTATE handler: the output buffer is exactly the
 * state's size, and the state is taken only on a finalized stream that
 * filled it. */
static bool load_state(struct peer *p, const uint8_t *zbuffer,
      uint32_t zsize, uint8_t *state, uint32_t size)
{
   uint32_t rd = 0, wn = 0;
   enum trans_stream_error zerr = TRANS_STREAM_ERROR_NONE;
   p->inflate->set_in(p->inflate_stream, zbuffer, zsize);
   p->inflate->set_out(p->inflate_stream, state, size);
   if (!p->inflate->trans(p->inflate_stream, true, &rd, &wn, &zerr))
      return false;
   return zerr == TRANS_STREAM_ERROR_NONE && wn == size;
}

static void t_advertised(void)
{
   uint32_t peer_offer = NETPLAY_COMPRESSION_ZLIB; /* stock RetroArch with zlib */

   printf("   advertised: zlib, in a build without HAVE_ZLIB\n");
#ifdef HAVE_ZLIB
   CHECK(0, "the test must build without HAVE_ZLIB, like the Android engine");
#endif
   CHECK(NETPLAY_COMPRESSION_SUPPORTED & NETPLAY_COMPRESSION_ZLIB,
         "NETPLAY_COMPRESSION_SUPPORTED is 0x%x, without the zlib bit",
         (unsigned)NETPLAY_COMPRESSION_SUPPORTED);
   /* select_compression() keeps what both sides support */
   CHECK((peer_offer & NETPLAY_COMPRESSION_SUPPORTED) == NETPLAY_COMPRESSION_ZLIB,
         "a peer offering zlib does not negotiate zlib");
}

static void t_engine_backend(void)
{
   printf("   engine backend: the built-in DEFLATE codec\n");
   CHECK(trans_stream_get_zlib_deflate_backend() == &deflate_deflate_backend,
         "zlib deflate backend is %s",
         trans_stream_get_zlib_deflate_backend()->ident);
   CHECK(trans_stream_get_zlib_inflate_backend() == &deflate_inflate_backend,
         "zlib inflate backend is %s",
         trans_stream_get_zlib_inflate_backend()->ident);
}

/* Several states through the same pair of streams, from one peer to the
 * other, each checked byte for byte. */
static void exchange(struct peer *from, struct peer *to)
{
   static const uint32_t sizes[] = { 1, 4096, 65536, 827340, 3 * 1048576 + 17 };
   unsigned i;

   printf("   %s -> %s\n", from->name, to->name);
   for (i = 0; i < sizeof(sizes) / sizeof(sizes[0]); i++)
   {
      uint32_t size     = sizes[i];
      uint32_t zsize    = size * 2 + 64; /* netplay: state_size * 2 */
      uint8_t *state    = (uint8_t*)malloc(size);
      uint8_t *zbuffer  = (uint8_t*)malloc(zsize);
      uint8_t *loaded   = (uint8_t*)malloc(size);
      uint32_t wn;
      clock_t  t0;

      fill_state(state, size, i + 1);
      memset(loaded, 0xA5, size);

      t0 = clock();
      wn = send_state(from, state, size, zbuffer, zsize);
      CHECK(wn > 0, "%u bytes: %s failed to compress", (unsigned)size, from->name);
      if (wn > 0)
      {
         bool ok = load_state(to, zbuffer, wn, loaded, size);
         CHECK(ok, "%u bytes: %s failed to load %s's state",
               (unsigned)size, to->name, from->name);
         CHECK(ok && memcmp(state, loaded, size) == 0,
               "%u bytes: %s's state differs after %s loaded it",
               (unsigned)size, from->name, to->name);
         printf("      %8u bytes -> %8u (%.1f ms)\n", (unsigned)size,
               (unsigned)wn, (double)(clock() - t0) * 1000.0 / CLOCKS_PER_SEC);
      }

      free(state);
      free(zbuffer);
      free(loaded);
   }
}

/* A damaged payload is refused, never loaded half-filled. */
static void t_truncated(struct peer *from, struct peer *to)
{
   uint32_t size   = 65536;
   uint8_t *state  = (uint8_t*)malloc(size);
   uint8_t *zbuf   = (uint8_t*)malloc(size * 2);
   uint8_t *loaded = (uint8_t*)malloc(size);
   uint32_t wn;

   printf("   %s refuses a truncated state from %s\n", to->name, from->name);
   fill_state(state, size, 99);
   wn = send_state(from, state, size, zbuf, size * 2);
   CHECK(wn > 16, "compress");
   if (wn > 16)
      CHECK(!load_state(to, zbuf, wn / 2, loaded, size),
            "a truncated state was accepted");

   /* A truncated stream leaves the decoder mid-stream; netplay drops the
    * connection after the NAK, and the next session has new streams.
    * Those serve a whole state again. */
   to->inflate->stream_free(to->inflate_stream);
   to->inflate_stream = to->inflate->stream_new();
   wn = send_state(from, state, size, zbuf, size * 2);
   CHECK(wn > 0 && load_state(to, zbuf, wn, loaded, size)
         && memcmp(state, loaded, size) == 0,
         "a whole state after the truncated one did not load");

   free(state);
   free(zbuf);
   free(loaded);
}

int main(void)
{
   struct peer android, android2, desktop;

   printf("netplay compression: Android engine <-> stock RetroArch\n");
   t_advertised();
   t_engine_backend();

   peer_init(&android,  "android",  trans_stream_get_zlib_deflate_backend());
   peer_init(&android2, "android2", trans_stream_get_zlib_deflate_backend());
   peer_init(&desktop,  "desktop",  &zlib_deflate_backend);

   exchange(&android, &desktop);
   exchange(&desktop, &android);
   exchange(&android, &android2);
   t_truncated(&desktop, &android);
   t_truncated(&android, &desktop);

   peer_free(&android);
   peer_free(&android2);
   peer_free(&desktop);

   if (failures)
   {
      printf("FAILED: %u of %u checks\n", failures, checks);
      return 1;
   }
   printf("ok: %u checks\n", checks);
   return 0;
}
