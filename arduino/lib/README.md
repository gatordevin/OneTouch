# Shared Arduino Libraries

Place shared Arduino libraries here. These can be symlinked or copied to your Arduino libraries folder.

## Recommended Libraries

- **ODriveArduino** - ODrive UART communication
- **Nanopb** - Lightweight Protocol Buffers for embedded

## Nanopb Proto Generation

To generate nanopb-compatible headers from the shared proto files:

```bash
# Install nanopb
pip install nanopb

# Generate from proto files (from project root)
nanopb_generator --proto-path=src/main/proto src/main/proto/onetouch/*.proto --output-dir=arduino/lib/proto
```

This will create `.pb.h` and `.pb.c` files compatible with Arduino.

