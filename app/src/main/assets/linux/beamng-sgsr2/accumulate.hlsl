// Adapted from Qualcomm Snapdragon Game Studios' SGSR 2 two-pass fragment
// upscaler, using BeamNG's existing FSR 3 motion, disocclusion and history.
// The FSR 3 preparation passes and final optional RCAS remain in the graph.
static const int2 SkySgsrOffsets[5] = {
    int2(0, 1), int2(1, 0), int2(-1, 0), int2(0, 0), int2(0, -1)
};

float SkySgsrLanczos(float base)
{
    float y = base - 1.0;
    float y2 = y * y;
    return (0.75 * y + y2) * y2;
}

[numthreads(8, 8, 1)]
void main(uint2 pixel : SV_DispatchThreadID)
{
    if (any(pixel >= uint2(UpscaleSize())))
        return;

    float2 renderSize = float2(RenderSize());
    float2 outputSize = float2(UpscaleSize());
    float2 uv = (float2(pixel) + 0.5) / outputSize;
    float2 jitter = Jitter();
    int2 source = clamp(int2(uv * renderSize + jitter), int2(0, 0), RenderSize() - 1);
    int2 motionPixel = min(int2(uv * renderSize), RenderSize() - 1);
    float2 motionUv = LoadDilatedMotionVector(motionPixel);
    float2 historyUv = uv + motionUv;
    bool reset = FrameIndex() == 0.0 || any(historyUv < 0.0) || any(historyUv >= 1.0)
        || any(UpscaleSize() != PreviousFrameUpscaleSize());
    float2 historySampleUv = ClampUv(saturate(historyUv), PreviousFrameUpscaleSize(), MaxUpscaleSize());
    float3 history = reset ? 0.0 : SampleHistory(historySampleUv).rgb * DeltaPreExposure();

    float4 masks = SampleDilatedReactiveMasks(ClampUv((uv * renderSize + jitter) / renderSize, RenderSize(), MaxRenderSize()));
    float depthClip = saturate(max(masks[REACTIVE], masks[DISOCCLUSION]));
    float motionLength = length(2.0 * motionUv * outputSize);
    float scaleX = outputSize.x / renderSize.x;
    float areaScale = scaleX * outputSize.y / renderSize.y;
    float boxScaling = min(20.0, areaScale * areaScale * areaScale);
    float kernel = 0.5 * lerp(scaleX, max(1.0, 0.3 + 0.3 * scaleX), 0.25 * depthClip);
    float curve = lerp(-2.0, -3.0, saturate(motionLength * 0.02));
    float2 delta = float2(source) + 0.5 - jitter - uv * renderSize;

    float3 sum = 0.0;
    float weightSum = 0.0;
    float3 mean = 0.0;
    float3 secondMoment = 0.0;
    float boxWeightSum = 0.0;
    float3 boxMin = LoadInputColor(source);
    float3 boxMax = boxMin;
    [unroll]
    for (int i = 0; i < 5; ++i) {
        int2 offset = SkySgsrOffsets[i];
        float3 color = LoadInputColor(clamp(source + offset, int2(0, 0), RenderSize() - 1));
        float2 position = delta + offset;
        float radius = dot(position, position);
        float weight = SkySgsrLanczos(saturate(radius * kernel * kernel));
        sum += color * weight;
        weightSum += weight;
        float boxWeight = exp(radius * curve);
        mean += color * boxWeight;
        secondMoment += color * color * boxWeight;
        boxWeightSum += boxWeight;
        boxMin = min(boxMin, color);
        boxMax = max(boxMax, color);
    }

    mean /= boxWeightSum;
    float3 deviation = sqrt(abs(secondMoment / boxWeightSum - mean * mean));
    float3 spatial = abs(weightSum) > 1e-6 ? sum / weightSum : LoadInputColor(source);
    spatial = clamp(spatial, boxMin - 0.075, boxMax + 0.075);
    float spatialWeight = max(0.0, weightSum / 3.0);
    // Qualcomm's depth confidence increases history retention, so invert the
    // disocclusion amount when determining the maximum eligible history weight.
    float historyWeight = 1.0 - depthClip;
    historyWeight = min(historyWeight, lerp(historyWeight, spatialWeight * 10.0, saturate(10.0 * motionLength)));
    historyWeight = min(historyWeight, lerp(historyWeight, spatialWeight, saturate(motionLength * 0.05)));
    float boxSize = lerp(boxScaling, 1.0, max(depthClip, saturate(motionLength * 0.05)));
    boxMin = max(boxMin, mean - deviation * boxSize);
    boxMax = min(boxMax, mean + deviation * boxSize);
    float3 clipped = clamp(history, boxMin, boxMax);
    float retention = any(history < boxMin) || any(history > boxMax) ? 0.0 : 1.0;
    history = lerp(clipped, history, retention);
    historyWeight = lerp(min(historyWeight, 0.1), historyWeight, retention);
    float blend = reset ? 1.0 : saturate(spatialWeight / max(1.192e-7, spatialWeight + historyWeight));
    float3 output = lerp(history, spatial, blend);
    StoreInternalColorAndWeight(pixel, float4(output, 0.0));
#if !FSR3_ACCUMULATE_SHARPEN
    StoreUpscaledOutput(pixel, output);
#endif
    StoreNewLocks(pixel, 0.0);
}
