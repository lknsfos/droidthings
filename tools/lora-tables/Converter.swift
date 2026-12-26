import Diffusion
import Foundation
import ModelOp
import ModelZoo
import NNC

/// Turns a LoRA from a .safetensors file into the format of Draw Things.
///
///     lora-converter <file.safetensors> <output folder> <output name.ckpt> <version>
///
/// Prints lines with "progress <0 to 1>" and at last one line of JSON. It is a program of its own because the
/// importer stops the whole process when it meets a file that it can't handle.
@main
enum Converter {
  private struct Result: Codable {
    var version: ModelVersion
    var isLoHa: Bool
    var embedding: Bool
    var tensors: Int
  }

  static func fail(_ message: String) -> Never {
    FileHandle.standardError.write(Data((message + "\n").utf8))
    exit(1)
  }

  static func main() throws {
    setvbuf(stdout, nil, _IOLBF, 0)
    let arguments = CommandLine.arguments
    if arguments.count == 4, arguments[1] == "tables", let version = ModelVersion(rawValue: arguments[2]) {
      try writeTables(version, to: arguments[3])
      return
    }
    guard arguments.count == 5, let version = ModelVersion(rawValue: arguments[4]) else {
      fail("Usage: lora-converter <file> <folder> <name> <version>")
    }
    let folder = URL(fileURLWithPath: arguments[2], isDirectory: true)
    ModelZoo.externalUrls = [folder]
    do {
      let (found, embedding, _, isLoHa) = try LoRAImporter.import(
        downloadedFile: arguments[1], name: arguments[3], filename: arguments[3], scaleFactor: 1,
        forceVersion: version
      ) { print("progress \($0)") }
      // With a wrong version nothing matches, and the importer writes an empty file without a complaint.
      var tensors = 0
      DynamicGraph().openStore(folder.appendingPathComponent(arguments[3]).path, flags: .readOnly) {
        tensors = $0.keys.count
      }
      let result = Result(version: found, isLoHa: isLoHa, embedding: embedding, tensors: tensors)
      print(String(decoding: try JSONEncoder().encode(result), as: UTF8.self))
    } catch LoRAImporter.Error.modelVersionFailed {
      fail("unknown version")
    }
  }

  /// Writes where the importer puts each layer:  lora-converter tables <version> <file.json>
  private static func writeTables(_ version: ModelVersion, to file: String) throws {
    func plain(_ mapping: ModelWeightMapping) -> [String: Any] {
      mapping.mapValues { element in
        var result: [String: Any] = ["to": Array(element)]
        if element.format == .I { result["in"] = true }
        if let offsets = element.offsets { result["offsets"] = offsets }
        if element.scale != 1 { result["scale"] = element.scale }
        if element.shift != 0 { result["shift"] = element.shift }
        if element.isBF16 { result["bf16"] = true }
        if !element.interleavedIndices.isEmpty {
          result["interleaved"] = element.interleavedIndices.sorted()
          result["heads"] = element.numberOfHeads
          result["head"] = element.headDimension
          if let part = element.interleavedDimension { result["part"] = part }
        }
        return result
      }
    }
    let (fixed, main, reverse, others) = LoRAImporter.modelWeightsMapping(
      by: version, qkNorm: false, dualAttentionLayers: [], format: [.diffusers, .generativeModels])
    var text1: ModelWeightMapping = [:]
    var text2: ModelWeightMapping = [:]
    if version == .v1 { text1 = StableDiffusionMapping.CLIPTextModel }
    if version == .sdxlBase {
      text1 = StableDiffusionMapping.CLIPTextModel
      text2 = StableDiffusionMapping.OpenCLIPTextModelG
      text2.merge(StableDiffusionMapping.OpenCLIPTextModelGTransformers) { v, _ in v }
    }
    let tables: [String: Any] = [
      "main": plain(main), "fixed": plain(fixed), "stacked": reverse.filter { $0.value.count > 1 },
      "others": others.map { ["model": $0.0, "layers": plain($0.1)] as [String: Any] }, "text1": plain(text1), "text2": plain(text2),
    ]
    try JSONSerialization.data(withJSONObject: tables, options: [.sortedKeys, .withoutEscapingSlashes]).write(
      to: URL(fileURLWithPath: file))
  }
}
