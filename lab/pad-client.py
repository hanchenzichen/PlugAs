#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""What a game sees: the gamepad through SDL, which most games on Linux and Steam build on. Needs libsdl2 and PySDL2."""
import os
os.environ.update(SDL_VIDEODRIVER="dummy", SDL_JOYSTICK_ALLOW_BACKGROUND_EVENTS="1")
import sys, time
import sdl2 as s


def say(*words):
    print(*words, flush=True)


s.SDL_Init(s.SDL_INIT_GAMECONTROLLER)
pad, end, event = None, time.time() + 90, s.SDL_Event()
for i in range(s.SDL_NumJoysticks()):
    say("SEEN", s.SDL_JoystickNameForIndex(i).decode(), "a game controller" if s.SDL_IsGameController(i) else "a joystick only")
while time.time() < end:
    while s.SDL_PollEvent(event):
        if event.type == s.SDL_CONTROLLERDEVICEADDED and not pad:
            pad = s.SDL_GameControllerOpen(event.cdevice.which)
            say("MAPPING", s.SDL_GameControllerMapping(pad).decode()); say("READY", s.SDL_GameControllerName(pad).decode())
        elif event.type in (s.SDL_CONTROLLERBUTTONDOWN, s.SDL_CONTROLLERBUTTONUP):
            say("IS", s.SDL_GameControllerGetStringForButton(event.cbutton.button).decode(), event.cbutton.state)
        elif event.type == s.SDL_CONTROLLERAXISMOTION:
            say("IS", s.SDL_GameControllerGetStringForAxis(event.caxis.axis).decode(), event.caxis.value)
    time.sleep(0.005)
