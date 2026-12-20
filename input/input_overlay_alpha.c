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

/* The alpha each image of the overlay's page is handed: the page's
 * opacity, a pressed desc's highlight, and 0 for a hidden image: one
 * the LED driver hides, or one lit by a frontend state that is off.
 * Kept apart from input_driver.c so that
 * samples/tasks/overlay can compile this file as it is against a stub
 * driver.
 *
 * The pass runs at every input poll; an image is set only when its
 * alpha has changed since it was last handed over. A driver may pay
 * for a set - D3D10/11/12 map the sprite buffer for each one, and the
 * threaded wrapper replays every image's alpha when any is set.
 *
 * A pack that names its LED images (overlayN_descM_led = K) is the
 * only source: the image of a desc naming LED K shows while K is lit.
 * ledN_map, which names a slot of whatever page is loaded, is for a
 * pack that names none, and reaches the image at that slot whatever
 * its desc does when pressed: an LED pack may put its lights on keys
 * or buttons.
 *
 * A desc lit by a frontend state (overlayN_descM_lit_by = fast_forward
 * or turbo) shows its image only while that state is on, with or
 * without the LED driver: a skin draws a toggle's "on" look that way
 * over its button. OpenEmux: one lit by "press" shows while the
 * overlay presses its binds, a button's "pressed" look. */

#include <boolean.h>

#ifdef HAVE_CONFIG_H
#include "../config.h"
#endif

#ifdef HAVE_OVERLAY

#include <string.h>

#include <retro_miscellaneous.h>

#include "input_overlay.h"
#include "../led/led_defines.h"

/* Hands image @i its alpha, unless it already has it. */
static void input_overlay_set_image_alpha(input_overlay_t *ol,
      unsigned i, float alpha)
{
   if (ol->alpha_sent && i < ol->alpha_cap)
   {
      if (ol->alpha_sent[i] == alpha)
         return;
      ol->alpha_sent[i] = alpha;
   }
   ol->iface->set_alpha(ol->iface_data, i, alpha);
}

void input_overlay_alpha_forget(input_overlay_t *ol)
{
   size_t i;
   if (!ol || !ol->alpha_sent)
      return;
   /* No alpha is negative: every image is set at the next pass. */
   for (i = 0; i < ol->alpha_cap; i++)
      ol->alpha_sent[i] = -1.0f;
}

uint8_t input_overlay_lit_by_parse(const char *name)
{
   if (name)
   {
      if (!strcmp(name, "fast_forward"))
         return OVERLAY_LIT_BY_FAST_FORWARD;
      if (!strcmp(name, "turbo"))
         return OVERLAY_LIT_BY_TURBO;
      /* OpenEmux: the slow-motion toggle */
      if (!strcmp(name, "slow_motion"))
         return OVERLAY_LIT_BY_SLOW_MOTION;
      /* OpenEmux: anchor mode */
      if (!strcmp(name, "anchor"))
         return OVERLAY_LIT_BY_ANCHOR;
      /* OpenEmux: the desc's own press */
      if (!strcmp(name, "press"))
         return OVERLAY_LIT_BY_PRESS;
   }
   return OVERLAY_LIT_BY_NONE;
}

/* OpenEmux: a button's "pressed" look shows while the overlay presses
 * every bind of its desc (a combo's together), whichever touch did:
 * the button's own, a combo's, or anchor mode holding it; a key's
 * (retrok_*, a keypad key) while the overlay holds that key. */
bool input_overlay_press_lit(const struct overlay_desc *desc,
      const input_overlay_state_t *state)
{
   size_t i;
   bool any = false;

   if (!desc || !state)
      return false;
   if (desc->type == OVERLAY_TYPE_KEYBOARD)
      return     desc->retro_key_idx
             &&  desc->retro_key_idx < RETROK_LAST
             && OVERLAY_GET_KEY(state, desc->retro_key_idx);
   for (i = 0; i < ARRAY_SIZE(desc->button_mask.data); i++)
   {
      uint32_t want = desc->button_mask.data[i];
      if ((state->buttons.data[i] & want) != want)
         return false;
      if (want)
         any = true;
   }
   return any;
}

bool input_overlay_image_hidden(const input_overlay_t *ol,
      unsigned image, uint32_t states,
      uint32_t lit, const unsigned *led_map)
{
   size_t i;

   if (!ol || !ol->active)
      return false;

   /* OpenEmux: a stick's arrow, while the stick is pushed */
   for (i = 0; i < ol->active->size; i++)
   {
      const struct overlay_desc *desc = &ol->active->descs[i];
      if (     desc->arrow
            && desc->image_index == image
            && OVERLAY_HAS_IMAGE(&desc->image)
            && !(desc->flags & OVERLAY_DESC_ARROW_SHOWN))
         return true;
   }

   if (ol->flags & INPUT_OVERLAY_HAS_LIT_BY)
   {
      for (i = 0; i < ol->active->size; i++)
      {
         const struct overlay_desc *desc = &ol->active->descs[i];
         if (     !desc->lit_by
               || desc->image_index != image
               || !OVERLAY_HAS_IMAGE(&desc->image))
            continue;
         /* OpenEmux: a pressed look, while the overlay presses it */
         if (desc->lit_by == OVERLAY_LIT_BY_PRESS)
         {
            if (!input_overlay_press_lit(desc, &ol->overlay_state))
               return true;
         }
         else if (!(states & (1u << (desc->lit_by - 1))))
            return true;
      }
   }

   if (!led_map)
      return false;

   if (ol->flags & INPUT_OVERLAY_HAS_LEDS)
   {
      for (i = 0; i < ol->active->size; i++)
      {
         const struct overlay_desc *desc = &ol->active->descs[i];
         if (     desc->led
               && desc->image_index == image
               && OVERLAY_HAS_IMAGE(&desc->image)
               && !(lit & (1u << (desc->led - 1))))
            return true;
      }
      return false;
   }

   for (i = 0; i < MAX_LEDS; i++)
      if (led_map[i] == image && !(lit & (1u << i)))
         return true;
   return false;
}

void input_overlay_hide_leds(input_overlay_t *ol,
      uint32_t lit, const unsigned *led_map)
{
   size_t i;

   if (!led_map || !ol || !ol->active || !ol->iface->set_alpha)
      return;

   if (ol->flags & INPUT_OVERLAY_HAS_LEDS)
   {
      for (i = 0; i < ol->active->size; i++)
      {
         const struct overlay_desc *desc = &ol->active->descs[i];
         if (     desc->led
               && OVERLAY_HAS_IMAGE(&desc->image)
               && !(lit & (1u << (desc->led - 1))))
            input_overlay_set_image_alpha(ol, desc->image_index, 0.0f);
      }
      return;
   }

   /* A map entry is read from the config with no range of its own
    * (unmapped is (unsigned)-1): only a slot the page has is touched. */
   for (i = 0; i < MAX_LEDS; i++)
      if (     led_map[i] < ol->active->load_images_size
            && !(lit & (1u << i)))
         input_overlay_set_image_alpha(ol, led_map[i], 0.0f);
}

void input_overlay_alpha_pass(input_overlay_t *ol, float mod,
      bool show_input, float opacity, uint32_t states,
      uint32_t lit, const unsigned *led_map)
{
   size_t i;
   size_t n;
   float *want;

   if (!ol || !ol->active || !ol->iface->set_alpha)
      return;

   if (ol->flags & (INPUT_OVERLAY_GAMEPAD_HIDDEN
                  | INPUT_OVERLAY_STYLUS_HIDDEN))
      mod  = 0.0f;
   n       = ol->active->load_images_size;
   want    = (ol->alpha_want && n <= ol->alpha_cap) ? ol->alpha_want : NULL;

   /* Without the scratch, every image is set as it is worked out, and
    * a pressed one twice. */
   for (i = 0; i < n; i++)
   {
      float a = input_overlay_image_hidden(ol,
                  (unsigned)i, states, lit, led_map) ? 0.0f : mod;
      if (want)
         want[i] = a;
      else
         ol->iface->set_alpha(ol->iface_data, (unsigned)i, a);
   }

   /* A pressed desc is lit, unless its image is hidden (an unlit LED,
    * a state that is off): that stays hidden whatever is pressed. */
   if (show_input)
   {
      for (i = 0; i < ol->active->size; i++)
      {
         const struct overlay_desc *desc = &ol->active->descs[i];
         if (     !desc->touch_mask
               || !OVERLAY_HAS_IMAGE(&desc->image)
               || desc->image_index >= n
               || input_overlay_image_hidden(ol,
                     desc->image_index, states, lit, led_map))
            continue;
         if (want)
            want[desc->image_index] = desc->alpha_mod * opacity;
         else
            ol->iface->set_alpha(ol->iface_data, desc->image_index,
                  desc->alpha_mod * opacity);
      }
   }

   if (want)
      for (i = 0; i < n; i++)
         input_overlay_set_image_alpha(ol, (unsigned)i, want[i]);
}

#endif
