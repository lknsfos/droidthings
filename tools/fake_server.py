"""A stand-in for Draw Things, for trying the app without a Mac.

    pip install grpcio grpcio-tools numpy fpzip
    python tools/fake_server.py [--no-tls] [--no-compression] [--secret S] [--port 7859]

From the Android emulator, connect to 10.0.2.2.
"""
import argparse, hashlib, json, struct, sys, tempfile, time
from concurrent import futures
from pathlib import Path

import fpzip
import grpc
import numpy as np
from grpc_tools import protoc

ROOT = Path(__file__).resolve().parent.parent
generated = tempfile.mkdtemp()
proto = ROOT / "core/src/main/proto"
protoc.main(["", f"-I{proto}", f"--python_out={generated}", f"--grpc_python_out={generated}", "imageService.proto"])
sys.path.insert(0, generated)
import imageService_pb2 as pb  # noqa: E402
import imageService_pb2_grpc as rpc  # noqa: E402

MODELS = [
    {"name": "Z Image Turbo 1.0 (6-bit)", "file": "z_image_turbo_1.0_q6p.ckpt", "version": "z_image", "default_scale": 16},
    {"name": "SDXL Base (v1.0)", "file": "sd_xl_base_1.0_f16.ckpt", "version": "sdxl_base_v0.9", "default_scale": 16},
    {"name": "Qwen Image Edit 2511 (6-bit)", "file": "qwen_image_edit_2511_q6p.ckpt", "version": "qwen_image", "default_scale": 16,
     "modifier": "qwenimage_edit_2511"},
]
LORAS = [{"name": name, "file": name.lower().replace(" ", "_") + "_lora_f16.ckpt", "version": version,
          "prefix": "inkwash style, sumi-e " if name == "Ink Wash" else ""}
         for version, names in {
             "z_image": ["Ink Wash", "Film Grain", "Soft Light", "Paper Cut", "Neon", "Watercolour", "Pencil", "Clay", "Pixel Art", "Fog"],
             "sdxl_base_v0.9": ["Offset Noise", "Old Photo"],
         }.items() for name in names]


def read(config, slot, kind, default=0):
    """Reads one scalar from a FlatBuffer table."""
    table = struct.unpack_from("<I", config, 0)[0]
    vtable = table - struct.unpack_from("<i", config, table)[0]
    offset = struct.unpack_from("<H", config, vtable + 4 + slot * 2)[0]
    return struct.unpack_from("<" + kind, config, table + offset)[0] if offset else default


def source_image(request):
    """The image to start from, or None. Draw Things itself refuses to go on when the size is wrong."""
    if not request.HasField("image"):
        return None
    data = {hashlib.sha256(c).digest(): c for c in request.contents}[request.image]
    codec, _, _, kind, _, count, height, width, channels = struct.unpack_from("<I8i", data)
    assert (codec, kind, count, channels) == (0, 0x20000, 1, 3), (codec, kind, count, channels)
    return np.frombuffer(data, np.float16, offset=68).reshape(height, width, channels).astype(np.float32)


def source_mask(request):
    """True where the source image is to change, or None. Draw Things reads the low 3 bits: 2 is drawn anew, 3 stays."""
    if not request.HasField("mask"):
        return None
    data = {hashlib.sha256(c).digest(): c for c in request.contents}[request.mask]
    codec, _, layout, kind, _, height, width, rest = struct.unpack_from("<I7i", data)
    assert (codec, layout, kind, rest) == (0, 1, 0x1000, 0), (codec, layout, kind, rest)
    mask = np.frombuffer(data, np.uint8, offset=68).reshape(height, width)
    assert set(np.unique(mask)) <= {2, 3}
    return mask == 2


class Service(rpc.ImageGenerationServiceServicer):
    def __init__(self, args):
        self.args = args
        self.files = [m["file"] for m in MODELS + LORAS]

    def tensor(self, array):
        height, width, channels = array.shape
        array = array.astype(np.float16)
        codec, data = 0, array.tobytes()
        if not self.args.no_compression:
            codec, data = 0xF7217, fpzip.compress(array.astype(np.float32)[None], precision=19, order="C")
        return struct.pack("<I16i", codec, 1, 2, 0x20000, 0, 1, height, width, channels, *[0] * 8) + data

    def Echo(self, request, context):
        print("Echo from", request.name, flush=True)
        if self.args.secret and request.sharedSecret != self.args.secret:
            return pb.EchoReply(sharedSecretMissing=True)
        dump = lambda items: json.dumps(items).encode()
        return pb.EchoReply(
            message=f"HELLO {request.name}", files=self.files,
            override=pb.MetadataOverride(models=dump(MODELS), loras=dump(LORAS)),
        )

    def FilesExist(self, request, context):
        return pb.FileExistenceResponse(files=request.files, existences=[f in self.files for f in request.files])

    def UploadFile(self, requests, context):
        """Like Draw Things, this checks the file and then lists only its name. Here it is thrown away."""
        start, received, digest = None, 0, hashlib.sha256()
        for request in requests:
            if request.HasField("initRequest"):
                start = request.initRequest
                if not start.filename.endswith(".ckpt"):
                    context.abort(grpc.StatusCode.INVALID_ARGUMENT, "Invalid file name")
                print(f"Upload of {start.filename}, {start.totalSize} bytes", flush=True)
                context.add_callback(lambda: print("Upload ended after", received, "bytes", flush=True))
                yield pb.UploadResponse(chunkUploadSuccess=True, filename=start.filename)
            else:
                if request.chunk.offset != received:
                    context.abort(grpc.StatusCode.DATA_LOSS, "Received chunk with unexpected offset")
                time.sleep(self.args.chunk_seconds)
                received += len(request.chunk.content)
                digest.update(request.chunk.content)
                yield pb.UploadResponse(chunkUploadSuccess=True, receivedOffset=received, filename=start.filename)
        if received != start.totalSize or digest.digest() != start.sha256:
            context.abort(grpc.StatusCode.DATA_LOSS, "File validation failed")
        self.files.append(start.filename)
        print("Uploaded", start.filename, flush=True)

    def GenerateImage(self, request, context):
        config = request.configuration
        width, height = read(config, 1, "H") * 64, read(config, 2, "H") * 64
        steps, seed = read(config, 4, "I"), read(config, 3, "I")
        print(f"Generate {request.prompt!r} {width}x{height} steps={steps} seed={seed} "
              f"guidance={read(config, 5, 'f'):.2f} sampler={read(config, 8, 'b')} shift={read(config, 49, 'f'):.2f}", flush=True)
        if request.HasField("override"):
            print("  told about", [lora["file"] for lora in json.loads(request.override.loras)], flush=True)
        source, strength = source_image(request), read(config, 6, "f")
        if source is not None:
            print(f"  from an image {source.shape}, strength {strength:.2f}, values {source.min():.2f} to {source.max():.2f}", flush=True)
            assert source.shape == (height, width, 3)
            steps = max(1, int(np.ceil(steps * strength - 0.001)))
        mask = source_mask(request)
        if mask is not None:
            assert mask.shape == (height, width)
            print(f"  only a painted area, {mask.mean():.1%} of the image", flush=True)
        context.add_callback(lambda: print("Call ended", flush=True))
        sign = pb.ImageGenerationSignpostProto
        yield pb.ImageGenerationResponse(currentSignpost=sign(textEncoded=sign.TextEncoded()))
        for step in range(1, steps + 1):
            time.sleep(self.args.step_seconds)
            if not context.is_active():
                return
            latent = np.random.default_rng(step).normal(0, 1, (height // 8, width // 8, 16)) * (1.5 - step / steps)
            yield pb.ImageGenerationResponse(
                currentSignpost=sign(sampling=sign.Sampling(step=step)), previewImage=self.tensor(latent))
        yield pb.ImageGenerationResponse(currentSignpost=sign(imageDecoded=sign.ImageDecoded()))
        image = picture(width, height, seed)
        if source is not None:
            image = source + (image - source) * min(strength, 0.6)
            if mask is not None:
                image = np.where(mask[..., None], image, source)
        data = self.tensor(image)
        yield pb.ImageGenerationResponse(downloadSize=len(data))
        size = 4 * 1024 * 1024
        for start in range(0, len(data), size):
            last = start + size >= len(data)
            yield pb.ImageGenerationResponse(
                generatedImages=[data[start:start + size]], scaleFactor=1,
                chunkState=pb.LAST_CHUNK if last else pb.MORE_CHUNKS)


def picture(width, height, seed):
    """Dunes under a sun: smooth gradients that make colour or row mix-ups obvious."""
    rng = np.random.default_rng(seed)
    y, x = np.mgrid[0:height, 0:width].astype(np.float32)
    y, x = y / height, x / width
    image = np.stack([0.95 - 0.5 * y, 0.45 + 0.3 * y, 0.35 + 0.5 * (1 - y)], -1)
    ratio = width / height
    image[((x - rng.uniform(0.25, 0.75)) * ratio) ** 2 + (y - 0.3) ** 2 < 0.012] = [1, 0.93, 0.7]
    for i in range(4):
        edge = 0.55 + i * 0.11 + 0.05 * np.sin(x * rng.uniform(4, 9) + rng.uniform(0, 6))
        image[y > edge] = np.array([0.75, 0.35, 0.2]) * (1 - i * 0.2)
    return image * 2 - 1


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=7859)
    parser.add_argument("--secret", default="")
    parser.add_argument("--no-tls", action="store_true")
    parser.add_argument("--no-compression", action="store_true")
    parser.add_argument("--step-seconds", type=float, default=0.5)
    parser.add_argument("--chunk-seconds", type=float, default=0.05)
    args = parser.parse_args()
    server = grpc.server(futures.ThreadPoolExecutor(4), options=[("grpc.max_receive_message_length", 1024 ** 3)])
    rpc.add_ImageGenerationServiceServicer_to_server(Service(args), server)
    address = f"0.0.0.0:{args.port}"
    if args.no_tls:
        server.add_insecure_port(address)
    else:
        keys = ROOT / "core/src/test/resources"
        pair = ((keys / "server.key").read_bytes(), (keys / "server.crt").read_bytes())
        server.add_secure_port(address, grpc.ssl_server_credentials([pair]))
    server.start()
    print("Listening on", address, flush=True)
    server.wait_for_termination()
