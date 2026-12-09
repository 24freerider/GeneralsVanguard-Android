// SPDX-License-Identifier: GPL-3.0-or-later
#include <SDL3/SDL.h>
#include <GLES3/gl3.h>
#include <d3d8gles.h>
#include <gles_thread.h>
#include <array>
#include <cassert>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>

static IDirect3DDevice8 *device;

static IDirect3DTexture8 *texture(D3DFORMAT format, UINT w, UINT h, UINT mips = 1)
{
    IDirect3DTexture8 *value = nullptr;
    assert(SUCCEEDED(device->CreateTexture(w, h, mips, 0, format, D3DPOOL_MANAGED, &value)));
    return value;
}

static void writeBc1(IDirect3DTexture8 *value, UINT mip, uint16_t color0, uint16_t color1, uint8_t indices)
{
    D3DLOCKED_RECT locked{};
    assert(SUCCEEDED(value->LockRect(mip, &locked, nullptr, 0)));
    const uint8_t block[8] = {uint8_t(color0), uint8_t(color0 >> 8), uint8_t(color1), uint8_t(color1 >> 8), indices, indices, indices, indices};
    const int blocksHigh = mip == 0 ? 2 : 1;
    for (int row = 0; row < blocksHigh; ++row)
        for (int x = 0; x < locked.Pitch; x += sizeof(block))
            std::memcpy(static_cast<uint8_t *>(locked.pBits) + row * locked.Pitch + x, block, sizeof(block));
    assert(SUCCEEDED(value->UnlockRect(mip)));
}

static void draw(IDirect3DTexture8 *value, float left, float top, float right, float bottom, float z, float u, float v, float span = 0.0f)
{
    struct Vertex { float x, y, z, rhw, u, v; };
    const Vertex quad[] = {{left, top, z, 1, u, v}, {right, top, z, 1, u + span, v},
                           {left, bottom, z, 1, u, v + span}, {right, bottom, z, 1, u + span, v + span}};
    device->SetTexture(0, value);
    assert(SUCCEEDED(device->DrawPrimitiveUP(D3DPT_TRIANGLESTRIP, 2, quad, sizeof(Vertex))));
}

static void pixel(const char *label, int x, int y, std::array<int, 3> wanted)
{
    GLubyte rgba[4]{};
    assert(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE);
    assert(glGetError() == GL_NO_ERROR);
    glReadPixels(x, 63 - y, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, rgba);
    std::printf("%s: %u,%u,%u,%u\n", label, rgba[0], rgba[1], rgba[2], rgba[3]);
    for (int i = 0; i < 3; ++i)
        assert(std::abs(wanted[i] - int(rgba[i])) < 3);
}

int main()
{
    if (!SDL_Init(SDL_INIT_VIDEO)) {
        std::fprintf(stderr, "%s\n", SDL_GetError());
        return 2;
    }
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_ES);
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3);
    SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 0);
    SDL_GL_SetAttribute(SDL_GL_DEPTH_SIZE, 24);
    SDL_GL_SetAttribute(SDL_GL_STENCIL_SIZE, 8);
    auto *window = SDL_CreateWindow("Vanguard renderer regression", 80, 64, SDL_WINDOW_OPENGL);
    if (!window) {
        std::fprintf(stderr, "%s\n", SDL_GetError());
        return 3;
    }
    auto *d3d = Direct3DCreate8_GLES(D3D_SDK_VERSION);
    D3DPRESENT_PARAMETERS params{};
    params.BackBufferWidth = 80;
    params.BackBufferHeight = 64;
    params.BackBufferFormat = D3DFMT_X8R8G8B8;
    params.EnableAutoDepthStencil = TRUE;
    params.AutoDepthStencilFormat = D3DFMT_D24S8;
    assert(SUCCEEDED(d3d->CreateDevice(0, D3DDEVTYPE_HAL, reinterpret_cast<HWND>(window), 0, &params, &device)));
    assert(d3d8gles_SetVirtualBackbuffer(80, 64, 80, 64, 0));
    auto *blue = texture(D3DFMT_DXT1, 8, 8);
    auto *green = texture(D3DFMT_DXT1, 8, 8);
    writeBc1(blue, 0, 0x001f, 0, 0);
    writeBc1(green, 0, 0x07e0, 0, 0);
    auto *mips = texture(D3DFMT_DXT1, 8, 8, 2);
    writeBc1(mips, 0, 0xffff, 0, 0);
    writeBc1(mips, 1, 0, 0xffff, 0xff);
    auto *atlas = texture(D3DFMT_A8R8G8B8, 2, 2);
    D3DLOCKED_RECT locked{};
    assert(SUCCEEDED(atlas->LockRect(0, &locked, nullptr, 0)));
    const uint32_t texels[4] = {0x80ff0000, 0x00ff0000, 0xff00ff00, 0xffff00ff};
    for (int y = 0; y < 2; ++y)
        std::memcpy(static_cast<uint8_t *>(locked.pBits) + y * locked.Pitch, texels + y * 2, 8);
    assert(SUCCEEDED(atlas->UnlockRect(0)));
    device->SetVertexShader(D3DFVF_XYZRHW | D3DFVF_TEX1);
    device->SetRenderState(D3DRS_CULLMODE, D3DCULL_NONE);
    device->SetTextureStageState(0, D3DTSS_COLOROP, D3DTOP_SELECTARG1);
    device->SetTextureStageState(0, D3DTSS_COLORARG1, D3DTA_TEXTURE);
    device->SetTextureStageState(0, D3DTSS_ALPHAOP, D3DTOP_SELECTARG1);
    device->SetTextureStageState(0, D3DTSS_ALPHAARG1, D3DTA_TEXTURE);
    device->SetTextureStageState(0, D3DTSS_MINFILTER, D3DTEXF_POINT);
    device->SetTextureStageState(0, D3DTSS_MAGFILTER, D3DTEXF_POINT);
    device->SetTextureStageState(0, D3DTSS_MIPFILTER, D3DTEXF_NONE);
    device->Clear(0, nullptr, D3DCLEAR_TARGET | D3DCLEAR_ZBUFFER, 0xff000000, 1, 0);
    device->BeginScene();
    draw(blue, 0, 0, 80, 64, 0.25f, 0.25f, 0.25f);
    draw(green, 0, 0, 80, 64, 0.75f, 0.25f, 0.25f);
    device->SetRenderState(D3DRS_ZENABLE, FALSE);
    device->SetRenderState(D3DRS_ZWRITEENABLE, FALSE);
    device->SetRenderState(D3DRS_ALPHABLENDENABLE, TRUE);
    device->SetRenderState(D3DRS_SRCBLEND, D3DBLEND_SRCALPHA);
    device->SetRenderState(D3DRS_DESTBLEND, D3DBLEND_INVSRCALPHA);
    draw(atlas, 8, 8, 32, 24, 0.5f, 0.25f, 0.25f);
    draw(atlas, 8, 32, 32, 56, 0.5f, 0.75f, 0.25f);
    device->SetTextureStageState(0, D3DTSS_MIPFILTER, D3DTEXF_POINT);
    draw(mips, 48, 8, 50, 10, 0.5f, 0.0f, 0.0f, 1.0f);
    device->EndScene();
    pixel("Near textured geometry occludes far geometry", 64, 32, {0, 0, 255});
    pixel("Semi-transparent UI atlas tile", 20, 16, {128, 0, 127});
    pixel("Transparent UI atlas tile", 20, 40, {0, 0, 255});
    pixel("Transparent lower BC1 mip with an opaque top mip", 48, 8, {0, 0, 255});
    device->SetTexture(0, nullptr);
    mips->Release();
    atlas->Release();
    green->Release();
    blue->Release();
    device->Release();
    d3d->Release();
    gxrt::stop();
    SDL_DestroyWindow(window);
    SDL_Quit();
}
