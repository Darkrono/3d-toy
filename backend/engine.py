"""Hunyuan3D multi-image inference. Imported only by the GPU worker."""
import os
from pathlib import Path

VIEWS = ("front", "left", "back", "right")


class HunyuanEngine:
    def __init__(self):
        import torch
        from hy3dgen.shapegen import Hunyuan3DDiTFlowMatchingPipeline
        from hy3dgen.rembg import BackgroundRemover

        if not torch.cuda.is_available():
            raise RuntimeError("NVIDIA CUDA GPU is not available.")
        self.torch = torch
        self.remove_background = BackgroundRemover()
        self.shape = Hunyuan3DDiTFlowMatchingPipeline.from_pretrained(
            "tencent/Hunyuan3D-2mv",
            subfolder="hunyuan3d-dit-v2-mv",
            variant="fp16",
        )
        self.paint = None

    def generate(self, photos: dict[str, Path], destination: Path, textured: bool, progress):
        from PIL import Image

        images = {}
        progress(10, "Removing backgrounds")
        for key in VIEWS:
            if key in photos:
                with Image.open(photos[key]) as image:
                    images[key] = self.remove_background(image.convert("RGB")).convert("RGBA")

        progress(25, "Reconstructing 3D geometry")
        with self.torch.inference_mode():
            mesh = self.shape(
                image=images,
                num_inference_steps=50,
                octree_resolution=380,
                num_chunks=20000,
                generator=self.torch.manual_seed(12345),
                output_type="trimesh",
            )[0]
            progress(65, "Generating textures" if textured else "Preparing mesh")
            if textured:
                from hy3dgen.texgen import Hunyuan3DPaintPipeline
                if self.paint is None:
                    self.paint = Hunyuan3DPaintPipeline.from_pretrained(
                        "tencent/Hunyuan3D-2", subfolder="hunyuan3d-paint-v2-0-turbo"
                    )
                mesh = self.paint(mesh, image=list(images.values()))
        progress(92, "Exporting GLB")
        if mesh is None:
            raise RuntimeError("Reconstruction returned no mesh.")
        mesh.export(str(destination), file_type="glb")
        with destination.open("rb") as f:
            if f.read(4) != b"glTF":
                raise RuntimeError("Generated file is not a valid GLB.")
        self.torch.cuda.empty_cache()
