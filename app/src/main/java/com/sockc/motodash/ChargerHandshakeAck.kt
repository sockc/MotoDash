package com.sockc.motodash

/**
 * Observed transport-only recognition of the first MLC handshake envelope.
 * Never interprets, stores, or returns any opaque initialization payload.
 * At most one confirmation for its header and one for its complete terminator.
 */
internal class ChargerHandshakeAck {
    enum class Action { HEADER_ACK, FRAGMENT, END_ACK, REJECT }
    enum class State { WAIT_HEADER, RECEIVE, COMPLETE, REJECTED }
    var state=State.WAIT_HEADER; private set
    var payloadBytes=0; private set
    private var next=1
    private fun reject():Action{state=State.REJECTED;return Action.REJECT}
    fun accept(frame:ByteArray):Action{
        if(state==State.REJECTED||state==State.COMPLETE)return Action.REJECT
        fun b(i:Int)=frame[i].toInt() and 255
        if(frame.size!=20||b(0)!=0x55||b(1)!=1)return reject()
        val part=b(2);val len=b(3)
        if(len !in 1..16||frame.drop(4+len).any{it.toInt()!=0})return reject()
        if(state==State.WAIT_HEADER){
            if(part!=0||len!=2||b(4)!=136||b(5)!=0)return reject()
            state=State.RECEIVE
            return Action.HEADER_ACK
        }
        if(part==255){
            if(len!=1||b(4)!=4||payloadBytes!=136||next!=10)return reject()
            state=State.COMPLETE
            return Action.END_ACK
        }
        if(part!=next||part !in 1..9||len!=minOf(16,136-payloadBytes))return reject()
        payloadBytes+=len;next++
        return Action.FRAGMENT
    }
}
