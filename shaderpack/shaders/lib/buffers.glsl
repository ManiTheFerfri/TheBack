/*
const int colortex0Format = RGBA16F; // Main HDR scene color
const int colortex1Format = RGBA16F; // View-space normal (xyz) + LabPBR smoothness (w)
const int colortex2Format = RGBA8;   // Raw albedo (rgb) + matId / 255.0 (a)
const int colortex3Format = RGBA16F; // LabPBR (R=F0, G=porosity/SSS, B=emissive, A=(blockLight*16+skyLight)/255 lightmap pack)
const int colortex4Format = RGBA16F; // R=SSAO (deferred.fsh), G=isEntity (1.0 from gbuffers_entities), B=handMask (written before deferred!), A=reserved
const int colortex5Format = RGBA16F; // G-buffer sampled vanilla lightmap rgb carried into deferred1.fsh; overwritten by HDR bloom highlight & 2-pass blur in composite3..5
const int colortex6Format = RGBA16F; // Translucent color (rgb) + signed alpha (a>0: water vBlockId==207, a<0: non-water translucency; alpha<0.001 discarded), written AFTER deferred1!
const bool colortex4Clear = true;
const bool colortex5Clear = true;
const bool colortex6Clear = true;
*/
