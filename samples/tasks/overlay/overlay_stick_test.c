/* Regression test for OpenEmux's sticks whose knob leaves the well:
 * input/input_overlay_stick.c, built from the tree. input_driver.c
 * grabs, moves and rests a stick with it (input_overlay_poll) and asks
 * it where a stick's arrow goes (input_overlay_update_arrows). The test
 * checks, on a 1000 x 2000 screen, so that the two axes differ:
 *
 *   1. the arrow names parse, anything else is no arrow;
 *   2. the knob follows the thumb past its range, up to the travel,
 *      where it stays in the thumb's direction with the full value;
 *   3. a small push is a small value, and the value is a circle: far
 *      past the limit the direction is still the thumb's;
 *   4. a touch near the centre is neutral; one further out pushes;
 *   5. next to the screen's edge the full value is still reached, and
 *      the knob is not cut;
 *   6. the finger that holds the stick keeps it;
 *   7. the arrow is beside the knob, turned to the push with its shape
 *      kept, inside the screen, for its own stick only, and not there
 *      at rest or once released.
 */

#include <stdio.h>
#include <string.h>
#include <math.h>

#include <boolean.h>
#include <retro_miscellaneous.h>
#include <libretro.h>

#include "../../../input/input_overlay.h"

#define W 1000.0f
#define H 2000.0f
#define PX 100.0f            /* the knob's box, half its side */
#define TRAVEL 2.0f

static const float screen[4] = { 0.0f, 0.0f, 1.0f, 1.0f };
static unsigned failures = 0;

static void check(bool cond, const char *what)
{
   if (cond)
      printf("  [pass] %s\n", what);
   else
   {
      printf("  [FAIL] %s\n", what);
      failures++;
   }
}

static bool near(float a, float b, float by) { return fabs(a - b) <= by; }

static struct overlay_desc stick_at(float x, float y)
{
   struct overlay_desc d;
   memset(&d, 0, sizeof(d));
   d.type         = OVERLAY_TYPE_ANALOG_LEFT;
   d.x            = d.x_shift = x / W;
   d.y            = d.y_shift = y / H;
   d.range_x      = PX / W;
   d.range_y      = PX / H;
   d.mod_x        = d.x - d.range_x;
   d.mod_y        = d.y - d.range_y;
   d.mod_w        = 2.0f * d.range_x;
   d.mod_h        = 2.0f * d.range_y;
   d.stick_travel = TRAVEL;
   d.touch_mask   = 1;
   return d;
}

/* Lands at the centre and moves by (@dx, @dy) pixels. */
static void push(struct overlay_desc *d, float dx, float dy, int16_t *a)
{
   input_overlay_stick_grab(d, d->x, d->y);
   input_overlay_stick_move(d, d->x + dx / W, d->y + dy / H, screen, a);
}

static float size(const int16_t *a)
{
   return (float)sqrt((float)a[0] * a[0] + (float)a[1] * a[1]) / 32767.0f;
}

static void test_parse(void)
{
   printf("parse\n");
   check(input_overlay_arrow_parse("analog_left")  == OVERLAY_ARROW_LEFT,  "analog_left");
   check(input_overlay_arrow_parse("analog_right") == OVERLAY_ARROW_RIGHT, "analog_right");
   check(input_overlay_arrow_parse("left")         == OVERLAY_ARROW_NONE,  "an unknown name is no arrow");
   check(input_overlay_arrow_parse(NULL)           == OVERLAY_ARROW_NONE,  "no name is no arrow");
}

static void test_travel(void)
{
   int16_t a[2];
   unsigned i;
   bool round = true;
   struct overlay_desc d = stick_at(500.0f, 1000.0f);

   printf("travel\n");
   push(&d, 150.0f, 0.0f, a);
   check(near(d.delta_x * W, 150.0f, 0.1f) && d.delta_y == 0.0f, "past its range, under the thumb");
   check(near(size(a), 0.75f, 0.01f), "three quarters of the way is three quarters of the value");
   push(&d, 20.0f, 0.0f, a);
   check(near(size(a), 0.1f, 0.01f), "a small push is a small value");
   push(&d, 0.0f, -900.0f, a);
   check(near(d.delta_y * H, -200.0f, 0.1f) && a[1] < -32700 && a[0] == 0, "at the limit, the full value upwards");

   for (i = 0; i < 360; i += 7)
   {
      double t = i * 3.14159265358979 / 180.0;
      float  c = (float)cos(t), s = (float)sin(t);
      push(&d, 460.0f * c, 460.0f * s, a);
      if (     !near(size(a), 1.0f, 0.001f)
            || !near(a[0] / 32767.0f, c, 0.001f) || !near(a[1] / 32767.0f, s, 0.001f)
            || !near(d.delta_x * W, 200.0f * c, 0.1f) || !near(d.delta_y * H, 200.0f * s, 0.1f))
         round = false;
   }
   check(round, "a full turn far past the limit keeps the thumb's direction, value and knob");

   push(&d, 0.0f, 0.0f, a);
   check(!a[0] && !a[1] && d.delta_x == 0.0f && d.delta_y == 0.0f, "no push, no value");
   push(&d, 100.0f, 0.0f, a);
   input_overlay_stick_rest(&d);
   check(d.delta_x == 0.0f && d.aim_x == 0.0f, "at rest the knob is centred");
}

static void test_landing(void)
{
   int16_t a[2];
   struct overlay_desc d = stick_at(500.0f, 1000.0f);
   float x = d.x + 40.0f / W, y = d.y + 20.0f / H;

   printf("landing\n");
   input_overlay_stick_grab(&d, x, y);
   input_overlay_stick_move(&d, x, y, screen, a);
   check(near(size(a), 0.0f, 0.001f), "near the centre: neutral");
   input_overlay_stick_move(&d, x - 100.0f / W, y, screen, a);
   check(near(a[0] / 32767.0f, -0.5f, 0.001f) && near(a[1] / 32767.0f, 0.0f, 0.001f), "and the push counts from there");

   x = d.x - 180.0f / W;
   input_overlay_stick_grab(&d, x, d.y);
   input_overlay_stick_move(&d, x, d.y, screen, a);
   check(near(a[0] / 32767.0f, -0.65f, 0.001f) && a[1] == 0, "beside the well: a push at once to that side");
   x = d.x - 250.0f / W;
   input_overlay_stick_grab(&d, x, d.y);
   input_overlay_stick_move(&d, x, d.y, screen, a);
   check(a[0] < -32700, "further out: the full value");
}

static void test_edge(void)
{
   int16_t a[2];
   struct overlay_desc d = stick_at(160.0f, 1000.0f);

   printf("edge\n");
   push(&d, -135.0f, 0.0f, a);
   check(near(size(a), 1.0f, 0.001f), "the full value where the thumb still has room");
   check(near(d.delta_x * W, -60.0f, 0.1f), "the knob stops at the edge");
   push(&d, 135.0f, 0.0f, a);
   check(near(size(a), 0.675f, 0.001f), "away from it, the whole travel");
   d = stick_at(60.0f, 1000.0f);
   push(&d, -50.0f, 0.0f, a);
   check(near(d.delta_x, 0.0f, 0.0001f), "a stick already over the edge is not moved inwards");
   check(near(size(a), 0.5f, 0.001f), "nor is its value all or nothing");
}

static void at(float *p, float x, float y)
{
   p[0] = x / W;
   p[1] = y / H;
}

static void test_taken(void)
{
   struct overlay_desc d = stick_at(500.0f, 1000.0f);
   float now[2][2], was[2][2];
   int   old[2];

   printf("second finger\n");
   /* Touch 1 held the stick, touch 0 a button; both moved a little. */
   d.old_touch_mask = 1u << 1;
   at(was[0], 900.0f, 1400.0f);
   at(was[1], 600.0f, 1000.0f);
   at(now[0], 905.0f, 1400.0f);
   at(now[1], 640.0f, 1000.0f);
   old[0] = 0;
   old[1] = 1;
   input_overlay_stick_track(&d, old, now, was, 2, 3u);
   check(d.stick_holder == 1 && !input_overlay_stick_taken(&d, 1), "the holding finger keeps it");
   check(input_overlay_stick_taken(&d, 0), "another does not take it");

   /* The button's finger lifts as another lands nearer to the stick. */
   at(now[0], 660.0f, 1100.0f);
   old[0] = 1;
   input_overlay_stick_track(&d, old, now, was, 2, 3u);
   check(d.stick_holder == 1, "of two matched to it, the nearest holds");

   /* The thumb lifts as another finger lands across the screen. */
   at(now[0], 990.0f, 1900.0f);
   input_overlay_stick_track(&d, old, now, was, 1, 2u);
   check(d.stick_holder == -1 && !input_overlay_stick_taken(&d, 0), "a jump is a new finger");

   /* A thumb rolls off a button, over nothing, and by the stick. */
   d.old_touch_mask = 0;
   d.stick_barred   = 0;
   at(was[0], 800.0f, 1000.0f);
   at(now[0], 760.0f, 1000.0f);
   old[0] = 0;
   input_overlay_stick_track(&d, old, now, was, 1, 1u);
   check(input_overlay_stick_taken(&d, 0), "one off a button does not take it");
   input_overlay_stick_track(&d, old, now, was, 1, 0);
   check(input_overlay_stick_taken(&d, 0), "nor later, until it lifts");
   old[0] = -1;
   input_overlay_stick_track(&d, old, now, was, 1, 0);
   check(!input_overlay_stick_taken(&d, 0), "a new finger does");
   old[0] = 0;
   input_overlay_stick_track(&d, old, now, was, 1, 0);
   check(!input_overlay_stick_taken(&d, 0), "and one that slides in from nothing");
   d.old_touch_mask = 1u << OVERLAY_MAX_TOUCH;
   input_overlay_stick_track(&d, old, now, was, 1, d.old_touch_mask);
   check(d.stick_holder == -1 && !input_overlay_stick_taken(&d, 0), "a shown input is no finger");
   d.stick_holder = 0;
   check(input_overlay_stick_taken(&d, 1), "of two that land at once, the first");
}

static void test_arrow(void)
{
   int16_t a[2];
   float q[8];
   unsigned i;
   bool turned = true, inside = true;
   struct overlay_desc d[3];

   printf("arrow\n");
   d[0] = stick_at(500.0f, 1000.0f);
   d[1] = stick_at(500.0f, 1000.0f);
   memset(&d[2], 0, sizeof(d[2]));
   d[2].arrow = OVERLAY_ARROW_LEFT;
   d[2].mod_w = 60.0f / W;
   d[2].mod_h = 60.0f / H;
   d[1].type  = OVERLAY_TYPE_ANALOG_RIGHT;

   check(!input_overlay_stick_arrow(d, 3, &d[0], q), "a desc with no arrow has none");
   check(!input_overlay_stick_arrow(d, 3, &d[2], q), "none at rest");
   push(&d[0], 10.0f, 0.0f, a);
   check(!input_overlay_stick_arrow(d, 3, &d[2], q), "none for a touch that barely moves");

   for (i = 0; i < 360; i += 5)
   {
      double t = i * 3.14159265358979 / 180.0;
      float  c = (float)cos(t), s = (float)sin(t);
      float  cx, cy, ex, ey;
      push(&d[0], 150.0f * c, 150.0f * s, a);
      if (!input_overlay_stick_arrow(d, 3, &d[2], q))
      {
         turned = false;
         break;
      }
      /* its centre, and its top edge as a vector along the push */
      cx = (q[0] + q[6]) / 2.0f * W;
      cy = (q[1] + q[7]) / 2.0f * H;
      ex = (q[2] - q[0]) * W;
      ey = (q[3] - q[1]) * H;
      if (     !near(cx, 500.0f + 280.0f * c, 0.2f) || !near(cy, 1000.0f + 280.0f * s, 0.2f)
            || !near(ex, 60.0f * c, 0.2f) || !near(ey, 60.0f * s, 0.2f))
         turned = false;
   }
   check(turned, "beside the knob, turned to the push, its shape kept");

   d[2].arrow = OVERLAY_ARROW_RIGHT;
   check(!input_overlay_stick_arrow(d, 3, &d[2], q), "the other stick has its own");
   push(&d[1], 0.0f, 150.0f, a);
   check(input_overlay_stick_arrow(d, 3, &d[2], q) && near((q[1] + q[7]) / 2.0f * H, 1280.0f, 0.2f), "both at once");
   d[2].arrow = OVERLAY_ARROW_LEFT;

   d[0] = stick_at(160.0f, 1850.0f);
   for (i = 0; i < 8; i++)
   {
      double t = i * 3.14159265358979 / 4.0;
      push(&d[0], 300.0f * (float)cos(t), 300.0f * (float)sin(t), a);
      if (     !input_overlay_stick_arrow(d, 3, &d[2], q)
            || (q[0] + q[6]) / 2.0f * W < 29.9f || (q[1] + q[7]) / 2.0f * H > H - 29.9f)
         inside = false;
   }
   check(inside, "inside the screen next to its corner");
   d[0].touch_mask = 0;
   check(!input_overlay_stick_arrow(d, 3, &d[2], q), "none once released");
   d[0].touch_mask   = 1;
   d[0].stick_travel = 0.0f;
   check(!input_overlay_stick_arrow(d, 3, &d[2], q), "none for a plain stick");
}

int main(void)
{
   test_parse();
   test_travel();
   test_landing();
   test_edge();
   test_taken();
   test_arrow();
   if (failures)
   {
      printf("%u FAILED\n", failures);
      return 1;
   }
   printf("all passed\n");
   return 0;
}
