package com.example.ai.runtime

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.nio.ByteBuffer
import java.nio.ByteOrder

object OnnxTensorHelper {

  /**
   * Creates an NCHW tensor matching [expectedType] (supports FLOAT and FLOAT16).
   */
  fun createFloatOrFp16Tensor(
    env: OrtEnvironment,
    data: FloatArray,
    shape: LongArray,
    expectedType: OnnxJavaType?,
  ): OnnxTensor {
    return if (expectedType == OnnxJavaType.FLOAT16) {
      val shortBuf =
        ByteBuffer.allocateDirect(data.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
      for (i in data.indices) {
        shortBuf.put(i, floatToHalfBits(data[i]))
      }
      shortBuf.rewind()
      OnnxTensor.createTensor(env, shortBuf, shape, OnnxJavaType.FLOAT16)
    } else {
      val floatBuf =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
      floatBuf.put(data)
      floatBuf.rewind()
      OnnxTensor.createTensor(env, floatBuf, shape)
    }
  }

  /**
   * Reads a FLOAT or FLOAT16 output OnnxTensor into a FloatArray.
   */
  fun readTensorAsFloatArray(tensor: OnnxTensor, maxElements: Int? = null): FloatArray {
    return if (tensor.info.type == OnnxJavaType.FLOAT16) {
      val sBuf = tensor.shortBuffer
      val count = maxElements?.coerceAtMost(sBuf.capacity()) ?: sBuf.capacity()
      FloatArray(count) { i -> halfBitsToFloat(sBuf.get(i)) }
    } else {
      val fBuf = tensor.floatBuffer
      val count = maxElements?.coerceAtMost(fBuf.capacity()) ?: fBuf.capacity()
      FloatArray(count) { i -> fBuf.get(i) }
    }
  }

  fun floatToHalfBits(value: Float): Short {
    val fBits = java.lang.Float.floatToIntBits(value)
    val sign = (fBits ushr 16) and 0x8000
    var valBits = (fBits and 0x7FFFFFFF) + 0x1000
    if (valBits >= 0x47800000) {
      if ((fBits and 0x7FFFFFFF) >= 0x47800000) {
        return if (valBits < 0x7F800000) {
          (sign or 0x7C00).toShort()
        } else {
          (sign or 0x7C00 or ((fBits and 0x007FFFFF) ushr 13)).toShort()
        }
      }
      return (sign or 0x7BFF).toShort()
    }
    if (valBits >= 0x38800000) {
      return (sign or ((valBits - 0x38000000) ushr 13)).toShort()
    }
    if (valBits < 0x33000000) {
      return sign.toShort()
    }
    valBits = (fBits and 0x7FFFFFFF) ushr 23
    return (sign or
        (((fBits and 0x007FFFFF) or 0x00800000) + (0x800000 ushr (valBits - 102)) ushr
          (126 - valBits)))
      .toShort()
  }

  fun halfBitsToFloat(hBits: Short): Float {
    val bits = hBits.toInt() and 0xFFFF
    var mant = bits and 0x03FF
    var exp = bits and 0x7C00
    if (exp == 0x7C00) {
      exp = 0x3FC00
    } else if (exp != 0) {
      exp += 0x1C000
      if (mant == 0 && exp > 0x1C400) {
        return java.lang.Float.intBitsToFloat(((bits and 0x8000) shl 16) or (exp shl 13) or 0x03FF)
      }
    } else if (mant != 0) {
      exp = 0x1C400
      do {
        mant = mant shl 1
        exp -= 0x400
      } while ((mant and 0x0400) == 0)
      mant = mant and 0x03FF
    }
    return java.lang.Float.intBitsToFloat(((bits and 0x8000) shl 16) or ((exp or mant) shl 13))
  }
}
