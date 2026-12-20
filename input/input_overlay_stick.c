/*  RetroArch - A frontend for libretro.
 *  Copyright (C) 2011-2026 - The RetroArch team
 *
 *  RetroArch is free software: you can redistribute it and/or modify it under the terms
 *  of the GNU General Public License as published by the Free Software Found-
 *  ation, either version 3 of the License, or (at your option) any later version.
 *
 *  RetroArch is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 *  without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR
 *  PURPOSE.  See the GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License along with RetroArch.
 *  If not, see <http://www.gnu.org/licenses/>.
 */

/* OpenEmux: an analog stick whose knob goes past its well
 * (overlayN_descM_stick_travel). The desc's range is the box its knob's
 * image is stretched over, at rest; the travel is how far the knob's
 * centre goes, in multiples of that range, and where the value peaks.
 * The push is limited to a circle, so past the limit the direction is
 * still the thumb's. Next to the edge of the screen the value peaks
 * where the thumb still has room, and the knob stops before it is cut.
 *
 * A touch that lands near the centre is the stick's neutral point; one
 * that lands further out is a push at once, counted from that far out.
 *
 * An arrow (overlayN_descM_arrow = analog_left or analog_right) is an
 * image beside the knob of that stick, turned to the push.
 *
 * Kept apart from input_driver.c so that samples/tasks/overlay can test
 * it as it ships. */

#include <string.h>
#include <math.h>

#include <boolean.h>

#include "input_overlay.h"

/* How far from the centre a landing touch is still neutral, in ranges. */
#define STICK_NEUTRAL     0.5f
/* The strip along the screen's edge a thumb does not reach, in ranges. */
#define STICK_EDGE        0.25f
/* The value never peaks in less than this share of the travel. */
#define STICK_LEAST_FULL  0.5f
/* The least push, as a share of the travel, that shows the arrow. */
#define STICK_ARROW_PUSH  0.12f

/* The furthest a held touch goes between two polls, in travels. */
#define STICK_JUMP        2.0f

/* The pointers of a touch mask, without the bit a shown input sets. */
#define STICK_POINTERS    ((1u << OVERLAY_MAX_TOUCH) - 1)

static float stick_clamp(float v, float lo, float hi)
{
   if (v < lo)
      return lo;
   return (v > hi) ? hi : v;
}

/* @v kept [half] inside [lo, hi], or at [rest] where that is closer to
 * the edge than that. */
static float stick_inside(float v, float rest, float half, float lo,
      float hi)
{
   lo += half;
   hi -= half;
   return stick_clamp(v, (rest < lo) ? rest : lo, (rest > hi) ? rest : hi);
}

uint8_t input_overlay_arrow_parse(const char *name)
{
   if (name)
   {
      if (!strcmp(name, "analog_left"))
         return OVERLAY_ARROW_LEFT;
      if (!strcmp(name, "analog_right"))
         return OVERLAY_ARROW_RIGHT;
   }
   return OVERLAY_ARROW_NONE;
}

void input_overlay_stick_track(struct overlay_desc *desc,
      const int *old_index, float (*now)[2], float (*was)[2], int count,
      uint32_t busy)
{
   uint32_t held   = desc->old_touch_mask & STICK_POINTERS;
   uint32_t barred = 0;
   float nearest   = desc->stick_travel * STICK_JUMP;
   float jump      = nearest;
   int i;

   desc->stick_holder = -1;
   for (i = 0; i < count; i++)
   {
      int old = old_index[i];
      float dx, dy, d;

      if (old < 0)
         continue;
      dx = (now[i][0] - was[old][0]) / desc->range_x;
      dy = (now[i][1] - was[old][1]) / desc->range_y;
      d  = (float)sqrt(dx * dx + dy * dy);
      if (d > jump)
         continue;

      if (held & (1u << old))
      {
         if (desc->stick_holder < 0 || d < nearest)
         {
            desc->stick_holder = i;
            nearest            = d;
         }
      }
      else if ((desc->stick_barred | busy) & (1u << old))
         barred |= 1u << i;
   }
   desc->stick_barred = barred;
}

bool input_overlay_stick_taken(const struct overlay_desc *desc,
      int touch_idx)
{
   if (desc->stick_holder >= 0)
      return desc->stick_holder != touch_idx;
   return (desc->stick_barred & (1u << touch_idx)) != 0;
}

void input_overlay_stick_grab(struct overlay_desc *desc, float x, float y)
{
   float dx = (x - desc->x_shift) / desc->range_x;
   float dy = (y - desc->y_shift) / desc->range_y;
   float d  = (float)sqrt(dx * dx + dy * dy);
   float w  = (d > STICK_NEUTRAL) ? STICK_NEUTRAL / d : 1.0f;

   desc->stick_x = desc->x_shift + dx * w * desc->range_x;
   desc->stick_y = desc->y_shift + dy * w * desc->range_y;
}

void input_overlay_stick_move(struct overlay_desc *desc, float x, float y,
      const float *screen, int16_t *analog)
{
   float travel = desc->stick_travel;
   float dx     = (x - desc->stick_x) / desc->range_x;
   float dy     = (y - desc->stick_y) / desc->range_y;
   float d      = (float)sqrt(dx * dx + dy * dy);
   float full   = travel;
   float value, reach;

   desc->aim_x  = desc->aim_y   = 0.0f;
   desc->delta_x = desc->delta_y = 0.0f;
   analog[0]    = analog[1]     = 0;
   if (d <= 0.0f)
      return;

   dx /= d;
   dy /= d;

   /* The way to the screen's edge from where the push counts, along
    * the push. */
   if (dx != 0.0f)
   {
      float room = ((dx > 0.0f ? screen[2] : screen[0]) - desc->stick_x)
            / desc->range_x;
      room = (room - (dx > 0.0f ? STICK_EDGE : -STICK_EDGE)) / dx;
      if (room < full)
         full = room;
   }
   if (dy != 0.0f)
   {
      float room = ((dy > 0.0f ? screen[3] : screen[1]) - desc->stick_y)
            / desc->range_y;
      room = (room - (dy > 0.0f ? STICK_EDGE : -STICK_EDGE)) / dy;
      if (room < full)
         full = room;
   }
   if (full < travel * STICK_LEAST_FULL)
      full = travel * STICK_LEAST_FULL;

   value         = (d < full) ? d / full : 1.0f;
   analog[0]     = (int16_t)(dx * value * 32767.0f);
   analog[1]     = (int16_t)(dy * value * 32767.0f);
   desc->aim_x   = dx * value;
   desc->aim_y   = dy * value;

   reach         = (d < travel) ? d : travel;
   desc->delta_x = stick_inside(
         desc->x_shift + dx * reach * desc->range_x, desc->x_shift,
         desc->range_x, screen[0], screen[2]) - desc->x_shift;
   desc->delta_y = stick_inside(
         desc->y_shift + dy * reach * desc->range_y, desc->y_shift,
         desc->range_y, screen[1], screen[3]) - desc->y_shift;
}

void input_overlay_stick_rest(struct overlay_desc *desc)
{
   desc->aim_x   = desc->aim_y   = 0.0f;
   desc->delta_x = desc->delta_y = 0.0f;
}

bool input_overlay_stick_arrow(const struct overlay_desc *descs,
      size_t size, const struct overlay_desc *arrow, float *quad)
{
   /* The image's corners, in the order the driver takes them. */
   static const float corners[4][2] = {
      { -1.0f, -1.0f }, { 1.0f, -1.0f }, { -1.0f, 1.0f }, { 1.0f, 1.0f }
   };
   enum overlay_type type = (arrow->arrow == OVERLAY_ARROW_RIGHT)
      ? OVERLAY_TYPE_ANALOG_RIGHT : OVERLAY_TYPE_ANALOG_LEFT;
   size_t i;
   unsigned k;

   if (arrow->arrow == OVERLAY_ARROW_NONE)
      return false;

   for (i = 0; i < size; i++)
   {
      const struct overlay_desc *stick = &descs[i];
      float hw, hh, size_x, size_y, push, ux, uy, cx, cy;

      if (     stick->type != type || stick->stick_travel <= 0.0f
            || !stick->touch_mask)
         continue;
      push = (float)sqrt(stick->aim_x * stick->aim_x
            + stick->aim_y * stick->aim_y);
      if (push < STICK_ARROW_PUSH)
         continue;

      ux     = stick->aim_x / push;
      uy     = stick->aim_y / push;
      /* The stick's range is a circle on the screen: turning in units
       * of it keeps the arrow's shape whatever the screen's. */
      hw     = stick->mod_w / 2.0f;
      hh     = stick->mod_h / 2.0f;
      size_x = arrow->mod_w / 2.0f / hw;
      size_y = arrow->mod_h / 2.0f / hh;
      /* Beside the knob, or over its rim where the screen ends. */
      cx     = stick->mod_x + hw + stick->delta_x
            + ux * (1.0f + size_x) * hw;
      cy     = stick->mod_y + hh + stick->delta_y
            + uy * (1.0f + size_x) * hh;
      cx     = stick_clamp(cx, size_x * hw, 1.0f - size_x * hw);
      cy     = stick_clamp(cy, size_x * hh, 1.0f - size_x * hh);

      for (k = 0; k < 4; k++)
      {
         float px        = corners[k][0] * size_x;
         float py        = corners[k][1] * size_y;
         quad[2 * k]     = cx + (ux * px - uy * py) * hw;
         quad[2 * k + 1] = cy + (uy * px + ux * py) * hh;
      }
      return true;
   }
   return false;
}
