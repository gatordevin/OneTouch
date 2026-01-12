#!/usr/bin/env python3
"""
AI Vision Server - Test server for OneTouch robot simulator.

Receives camera frames via ZeroMQ, processes them with a mock (or real) AI model,
and returns detection results.

Usage:
    python ai_server.py [--port 5570] [--mock] [--yolo]

Requirements:
    pip install pyzmq pillow numpy

For real YOLO inference:
    pip install ultralytics
"""

import argparse
import base64
import json
import time
import io
import sys
from dataclasses import dataclass, asdict
from typing import List, Optional

import zmq
from PIL import Image
import numpy as np


@dataclass
class Detection:
    label: str
    confidence: float
    x: float  # Normalized 0-1
    y: float
    width: float
    height: float
    classId: int


@dataclass
class AIResponse:
    cameraId: str
    frameNumber: int
    timestampMs: int
    detections: List[dict]
    inferenceTimeMs: float
    modelName: str


class MockDetector:
    """Mock detector that returns random detections for testing."""
    
    CLASSES = ["rock", "obstacle", "path", "vegetation", "slope", "flat_ground"]
    
    def __init__(self):
        self.frame_count = 0
        print("[MockDetector] Initialized - returning simulated detections")
    
    def detect(self, image: Image.Image) -> tuple[List[Detection], float]:
        """Simulate detection with random results."""
        start = time.time()
        
        # Simulate processing time (10-30ms)
        time.sleep(np.random.uniform(0.010, 0.030))
        
        self.frame_count += 1
        detections = []
        
        # Generate 0-3 random detections
        num_detections = np.random.randint(0, 4)
        for i in range(num_detections):
            label = np.random.choice(self.CLASSES)
            det = Detection(
                label=label,
                confidence=np.random.uniform(0.6, 0.98),
                x=np.random.uniform(0.1, 0.7),
                y=np.random.uniform(0.1, 0.7),
                width=np.random.uniform(0.1, 0.3),
                height=np.random.uniform(0.1, 0.3),
                classId=self.CLASSES.index(label)
            )
            detections.append(det)
        
        inference_time = (time.time() - start) * 1000
        return detections, inference_time


class YOLODetector:
    """Real YOLO detector using ultralytics."""
    
    def __init__(self, model_path: str = "yolov8n.pt"):
        try:
            from ultralytics import YOLO
            print(f"[YOLODetector] Loading model: {model_path}")
            self.model = YOLO(model_path)
            self.model.to('cuda' if self._has_cuda() else 'cpu')
            print(f"[YOLODetector] Model loaded on {'CUDA' if self._has_cuda() else 'CPU'}")
        except ImportError:
            print("ERROR: ultralytics not installed. Run: pip install ultralytics")
            sys.exit(1)
    
    def _has_cuda(self) -> bool:
        try:
            import torch
            return torch.cuda.is_available()
        except ImportError:
            return False
    
    def detect(self, image: Image.Image) -> tuple[List[Detection], float]:
        """Run YOLO inference on image."""
        start = time.time()
        
        # Convert PIL to numpy
        img_np = np.array(image)
        
        # Run inference
        results = self.model(img_np, verbose=False)[0]
        
        detections = []
        img_w, img_h = image.size
        
        for box in results.boxes:
            x1, y1, x2, y2 = box.xyxy[0].cpu().numpy()
            conf = float(box.conf[0])
            cls_id = int(box.cls[0])
            label = self.model.names[cls_id]
            
            # Convert to normalized coordinates
            det = Detection(
                label=label,
                confidence=conf,
                x=x1 / img_w,
                y=y1 / img_h,
                width=(x2 - x1) / img_w,
                height=(y2 - y1) / img_h,
                classId=cls_id
            )
            detections.append(det)
        
        inference_time = (time.time() - start) * 1000
        return detections, inference_time


class ColorAnalyzer:
    """Simple analyzer that detects dominant colors and basic features."""
    
    def __init__(self):
        print("[ColorAnalyzer] Initialized - analyzing terrain colors")
    
    def detect(self, image: Image.Image) -> tuple[List[Detection], float]:
        """Analyze image for terrain features based on color."""
        start = time.time()
        
        # Resize for faster processing
        small = image.resize((64, 64))
        pixels = np.array(small)
        
        detections = []
        
        # Analyze color regions
        # Green = vegetation, Brown = dirt, Gray = rock, Blue = sky
        hsv = self._rgb_to_hsv_batch(pixels)
        
        # Count terrain types by hue/saturation
        h, s, v = hsv[:,:,0], hsv[:,:,1], hsv[:,:,2]
        
        # Detect green vegetation (hue ~60-140, high saturation)
        green_mask = (h > 60) & (h < 140) & (s > 0.2)
        green_ratio = np.mean(green_mask)
        if green_ratio > 0.1:
            detections.append(Detection(
                label="vegetation",
                confidence=min(0.95, green_ratio + 0.5),
                x=0.0, y=0.5, width=1.0, height=0.5,
                classId=0
            ))
        
        # Detect brown dirt (hue ~20-40, medium saturation)
        brown_mask = (h > 15) & (h < 45) & (s > 0.15) & (s < 0.6)
        brown_ratio = np.mean(brown_mask)
        if brown_ratio > 0.1:
            detections.append(Detection(
                label="dirt_path",
                confidence=min(0.90, brown_ratio + 0.4),
                x=0.3, y=0.6, width=0.4, height=0.4,
                classId=1
            ))
        
        # Detect gray rock (low saturation, medium value)
        gray_mask = (s < 0.2) & (v > 0.2) & (v < 0.7)
        gray_ratio = np.mean(gray_mask)
        if gray_ratio > 0.15:
            detections.append(Detection(
                label="rock",
                confidence=min(0.85, gray_ratio + 0.3),
                x=0.2, y=0.4, width=0.3, height=0.3,
                classId=2
            ))
        
        # Detect bright areas (possible sky/horizon)
        bright_mask = (v > 0.8) & (s < 0.3)
        bright_ratio = np.mean(bright_mask[:32, :])  # Top half
        if bright_ratio > 0.2:
            detections.append(Detection(
                label="sky",
                confidence=min(0.95, bright_ratio + 0.4),
                x=0.0, y=0.0, width=1.0, height=0.3,
                classId=3
            ))
        
        inference_time = (time.time() - start) * 1000
        return detections, inference_time
    
    def _rgb_to_hsv_batch(self, rgb: np.ndarray) -> np.ndarray:
        """Convert RGB to HSV (0-360, 0-1, 0-1)."""
        rgb_norm = rgb.astype(np.float32) / 255.0
        r, g, b = rgb_norm[:,:,0], rgb_norm[:,:,1], rgb_norm[:,:,2]
        
        max_c = np.maximum(np.maximum(r, g), b)
        min_c = np.minimum(np.minimum(r, g), b)
        diff = max_c - min_c
        
        # Hue
        h = np.zeros_like(max_c)
        mask = diff > 0
        
        r_max = (max_c == r) & mask
        g_max = (max_c == g) & mask
        b_max = (max_c == b) & mask
        
        h[r_max] = 60 * (((g[r_max] - b[r_max]) / diff[r_max]) % 6)
        h[g_max] = 60 * (((b[g_max] - r[g_max]) / diff[g_max]) + 2)
        h[b_max] = 60 * (((r[b_max] - g[b_max]) / diff[b_max]) + 4)
        
        # Saturation
        s = np.where(max_c > 0, diff / max_c, 0)
        
        # Value
        v = max_c
        
        return np.stack([h, s, v], axis=-1)


def create_detector(args) -> object:
    """Create the appropriate detector based on arguments."""
    if args.yolo:
        return YOLODetector(args.model)
    elif args.mock:
        return MockDetector()
    else:
        return ColorAnalyzer()


def decode_image(request: dict) -> Image.Image:
    """Decode base64 image from request."""
    image_data = base64.b64decode(request['imageBase64'])
    return Image.open(io.BytesIO(image_data)).convert('RGB')


def run_server(port: int, detector):
    """Run the ZeroMQ REP server."""
    context = zmq.Context()
    socket = context.socket(zmq.REP)
    socket.bind(f"tcp://*:{port}")
    
    print(f"\n{'='*50}")
    print(f"  AI Vision Server")
    print(f"  Listening on tcp://*:{port}")
    print(f"  Detector: {detector.__class__.__name__}")
    print(f"{'='*50}\n")
    
    frame_count = 0
    total_inference_ms = 0
    
    try:
        while True:
            # Wait for request
            message = socket.recv()
            
            try:
                request = json.loads(message.decode('utf-8'))
                
                # Decode image
                image = decode_image(request)
                
                # Run detection
                detections, inference_ms = detector.detect(image)
                
                # Build response
                response = AIResponse(
                    cameraId=request['cameraId'],
                    frameNumber=request['frameNumber'],
                    timestampMs=request['timestampMs'],
                    detections=[asdict(d) for d in detections],
                    inferenceTimeMs=inference_ms,
                    modelName=detector.__class__.__name__
                )
                
                # Send response
                socket.send(json.dumps(asdict(response)).encode('utf-8'))
                
                # Stats
                frame_count += 1
                total_inference_ms += inference_ms
                
                if frame_count % 10 == 0:
                    avg_ms = total_inference_ms / frame_count
                    print(f"[Frame {frame_count}] {len(detections)} detections, "
                          f"{inference_ms:.1f}ms (avg: {avg_ms:.1f}ms)")
                    
            except Exception as e:
                print(f"Error processing request: {e}")
                error_response = {
                    "error": str(e),
                    "detections": [],
                    "inferenceTimeMs": 0,
                    "modelName": "error"
                }
                socket.send(json.dumps(error_response).encode('utf-8'))
                
    except KeyboardInterrupt:
        print(f"\n\nShutting down... Processed {frame_count} frames")
    finally:
        socket.close()
        context.term()


def main():
    parser = argparse.ArgumentParser(description='AI Vision Server for OneTouch Robot Simulator')
    parser.add_argument('--port', type=int, default=5570, help='ZeroMQ port (default: 5570)')
    parser.add_argument('--mock', action='store_true', help='Use mock detector (random results)')
    parser.add_argument('--yolo', action='store_true', help='Use YOLOv8 detector')
    parser.add_argument('--model', type=str, default='yolov8n.pt', help='YOLO model path')
    
    args = parser.parse_args()
    
    detector = create_detector(args)
    run_server(args.port, detector)


if __name__ == '__main__':
    main()

