#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
# Run on a Linux CUDA development instance with git, Python 3.10, nvcc, curl and a working NVIDIA driver.
# Install the PyTorch build compatible with the instance's CUDA version FIRST.
python -c 'import torch; assert torch.cuda.is_available(), "Install CUDA PyTorch first"'
if [ ! -d Hunyuan3D-2 ]; then
  git clone https://github.com/Tencent-Hunyuan/Hunyuan3D-2.git
fi
cd Hunyuan3D-2
python -m pip install -r requirements.txt
python -m pip install -e .
(cd hy3dgen/texgen/custom_rasterizer && python setup.py install)
(cd hy3dgen/texgen/differentiable_renderer && python setup.py install)
cd ..
python -m pip install -r requirements.txt
curl -fL https://cdn.jsdelivr.net/npm/@google/model-viewer@4.1.0/dist/model-viewer.min.js -o static/model-viewer.min.js
echo "Dependencies installed. Configure ANGLEFORGE_TOKEN and start the API."
