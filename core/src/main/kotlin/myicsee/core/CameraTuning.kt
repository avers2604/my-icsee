package myicsee.core

/** Strict representation checks for paired gain and packed sharpness values. */
object CameraTuning {
    private fun integer(value:Any?,min:Int,max:Int):Int? {
        val n=when(value){is Int->value.toLong();is Long->value;else->return null}
        return n.takeIf{it in min.toLong()..max.toLong()}?.toInt()
    }
    @JvmStatic fun sharpness(raw:Any?):Int? = integer(raw,0,65535)?.let{(it and 255).takeIf{n->n in 0..15}}
    @JvmStatic fun patchSharpness(raw:Any?,expected:Int,target:Int):Int? {
        if(target !in 0..15||expected==target||sharpness(raw)!=expected)return null
        return (checkNotNull(integer(raw,0,65535)) and 0xff00) or target
    }
    @JvmStatic fun pairedVolume(left:Any?,right:Any?,minimum:Int):Int? {
        require(minimum in 0..1)
        val l=integer(left,minimum,100)?:return null
        return l.takeIf{integer(right,minimum,100)==it}
    }
}
