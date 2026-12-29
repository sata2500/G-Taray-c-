"""Konuşma ağını 8 bitlik ağırlıklara indirir (hız ve boyut için).

pip install ai-edge-quantizer
python kucult.py dpdfnet2_48khz_hr.tflite app/src/main/assets/ses/konusma.tflite
Kaynak: huggingface.co/Ceva-IP/DPDFNet (Apache-2.0)
"""
import sys

from ai_edge_quantizer import quantizer, recipe

quantizer.Quantizer(sys.argv[1], recipe.dynamic_wi8_afp32()).quantize().export_model(sys.argv[2], overwrite=True)
