package com.autopilot.client.learning;

import java.util.Random;

/**
 * 客户端小型策略网络（两层 MLP，几百参数，无 GPU）。
 *
 * <p>输入为情境特征向量（血量/饥饿/威胁/昼夜/手持/地形，见 {@code LearningSystem#stateVector}），
 * 输出 {@link QTable.Action} 各动作的 Q 值；用示范（监督）+ 奖励信号（TD）在线训练，
 * 推理一次仅毫秒级、零 token，替代纯表格 ε-greedy 试错。</p>
 *
 * <p>训练为对目标动作的 Q 值做 MSE 梯度下降（标准两层反向传播，ReLU 隐藏层）。</p>
 */
public final class PolicyNetwork {

    private final int inputDim;
    private final int hiddenDim;
    private final int outputDim;
    private double[][] w1; // [hidden][input]
    private double[] b1;   // [hidden]
    private double[][] w2; // [output][hidden]
    private double[] b2;   // [output]

    public PolicyNetwork(int inputDim, int hiddenDim, int outputDim) {
        this.inputDim = inputDim;
        this.hiddenDim = hiddenDim;
        this.outputDim = outputDim;
        Random rnd = new Random(42L);
        double s1 = Math.sqrt(2.0 / inputDim);
        double s2 = Math.sqrt(2.0 / hiddenDim);
        this.w1 = new double[hiddenDim][inputDim];
        this.b1 = new double[hiddenDim];
        this.w2 = new double[outputDim][hiddenDim];
        this.b2 = new double[outputDim];
        for (int i = 0; i < hiddenDim; i++) {
            for (int j = 0; j < inputDim; j++) {
                this.w1[i][j] = rnd.nextGaussian() * s1;
            }
        }
        for (int i = 0; i < outputDim; i++) {
            for (int j = 0; j < hiddenDim; j++) {
                this.w2[i][j] = rnd.nextGaussian() * s2;
            }
        }
    }

    public int inputDim() {
        return this.inputDim;
    }

    /** 前向传播：返回各动作的 Q 值。 */
    public double[] forward(double[] x) {
        double[] h = new double[this.hiddenDim];
        for (int i = 0; i < this.hiddenDim; i++) {
            double sum = this.b1[i];
            for (int j = 0; j < this.inputDim; j++) {
                sum += this.w1[i][j] * x[j];
            }
            h[i] = Math.max(0.0, sum); // ReLU
        }
        double[] q = new double[this.outputDim];
        for (int i = 0; i < this.outputDim; i++) {
            double sum = this.b2[i];
            for (int j = 0; j < this.hiddenDim; j++) {
                sum += this.w2[i][j] * h[j];
            }
            q[i] = sum;
        }
        return q;
    }

    /** ε-greedy 选择动作下标。 */
    public int chooseAction(double[] x, double epsilon) {
        double[] q = forward(x);
        if (Math.random() < epsilon) {
            return (int) (Math.random() * this.outputDim);
        }
        int best = 0;
        for (int i = 1; i < this.outputDim; i++) {
            if (q[i] > q[best]) {
                best = i;
            }
        }
        return best;
    }

    /** 对目标动作的 Q 值做一步 MSE 梯度下降（在线 TD/监督训练）。 */
    public void train(double[] x, int action, double target, double lr) {
        // 前向（保存隐藏层）
        double[] h = new double[this.hiddenDim];
        for (int i = 0; i < this.hiddenDim; i++) {
            double sum = this.b1[i];
            for (int j = 0; j < this.inputDim; j++) {
                sum += this.w1[i][j] * x[j];
            }
            h[i] = Math.max(0.0, sum);
        }
        double[] q = new double[this.outputDim];
        for (int i = 0; i < this.outputDim; i++) {
            double sum = this.b2[i];
            for (int j = 0; j < this.hiddenDim; j++) {
                sum += this.w2[i][j] * h[j];
            }
            q[i] = sum;
        }

        double error = q[action] - target;

        // 输出层 → 隐藏层
        double[] dh = new double[this.hiddenDim];
        for (int j = 0; j < this.hiddenDim; j++) {
            dh[j] = this.w2[action][j] * error;
            this.w2[action][j] -= lr * h[j] * error;
        }
        this.b2[action] -= lr * error;

        // 隐藏层 → 输入层（ReLU 导数）
        for (int i = 0; i < this.hiddenDim; i++) {
            if (h[i] > 0.0) {
                double g = dh[i];
                for (int j = 0; j < this.inputDim; j++) {
                    this.w1[i][j] -= lr * g * x[j];
                }
                this.b1[i] -= lr * g;
            }
        }
    }

    /** 权重快照（持久化）。 */
    public double[][] snapshot() {
        double[][] out = new double[4][];
        out[0] = flatten(this.w1);
        out[1] = this.b1.clone();
        out[2] = flatten(this.w2);
        out[3] = this.b2.clone();
        return out;
    }

    /** 权重恢复。 */
    public void restore(double[][] s) {
        if (s == null || s.length < 4) {
            return;
        }
        unflatten(s[0], this.w1);
        copy(s[1], this.b1);
        unflatten(s[2], this.w2);
        copy(s[3], this.b2);
    }

    private static double[] flatten(double[][] m) {
        int rows = m.length;
        int cols = m[0].length;
        double[] out = new double[rows * cols];
        for (int i = 0; i < rows; i++) {
            System.arraycopy(m[i], 0, out, i * cols, cols);
        }
        return out;
    }

    private static void unflatten(double[] flat, double[][] m) {
        int rows = m.length;
        int cols = m[0].length;
        for (int i = 0; i < rows; i++) {
            System.arraycopy(flat, i * cols, m[i], 0, cols);
        }
    }

    private static void copy(double[] src, double[] dst) {
        System.arraycopy(src, 0, dst, 0, Math.min(src.length, dst.length));
    }
}
